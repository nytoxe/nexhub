using System.Runtime.InteropServices;
using System.Runtime.Versioning;

namespace NvidiaBridge;

public sealed record PerfSample(double? GpuPercent, double? DedicatedMb, double? SharedMb, double ShaderCacheMb, bool ShaderCompiling);

/// <summary>
/// Charge et mémoire de la carte, lues dans les compteurs de Windows (les mêmes que le Gestionnaire des tâches). Les noms anglais sont
/// imposés : les compteurs sont traduits sur un Windows en français.
/// </summary>
[SupportedOSPlatform("windows")]
public sealed unsafe class PerfMonitor : IDisposable
{
    [DllImport("pdh.dll", CharSet = CharSet.Unicode)] private static extern uint PdhOpenQueryW(string? source, nint user, out nint query);
    [DllImport("pdh.dll", CharSet = CharSet.Unicode)] private static extern uint PdhAddEnglishCounterW(nint query, string path, nint user, out nint counter);
    [DllImport("pdh.dll")] private static extern uint PdhCollectQueryData(nint query);
    [DllImport("pdh.dll")] private static extern uint PdhGetFormattedCounterArrayW(nint counter, uint format, ref uint size, out uint count, byte* items);
    [DllImport("pdh.dll")] private static extern uint PdhCloseQuery(nint query);
    [StructLayout(LayoutKind.Sequential)] private struct Item { public char* Name; public uint Status; public double Value; }
    private const uint FormatDouble = 0x200, NoCap100 = 0x8000, MoreData = 0x800007D2;

    private readonly nint _query, _load, _dedicated, _shared; private readonly ShaderCacheWatcher _shaders = new();
    public PerfMonitor()
    {
        if (PdhOpenQueryW(null, 0, out _query) != 0) { _query = 0; return; }
        _load = Add(@"\GPU Engine(*)\Utilization Percentage"); _dedicated = Add(@"\GPU Adapter Memory(*)\Dedicated Usage"); _shared = Add(@"\GPU Adapter Memory(*)\Shared Usage"); PdhCollectQueryData(_query);
    }
    private nint Add(string path) => PdhAddEnglishCounterW(_query, path, 0, out var c) == 0 ? c : 0;

    /// <summary>À appeler environ une fois par seconde. null = donnée indisponible, jamais remplacée par une estimation.</summary>
    public PerfSample Sample(string luid)
    {
        if (_query != 0) PdhCollectQueryData(_query); var (mb, busy) = _shaders.Sample();
        // Charge = moteur le plus occupé (3D, calcul, copie…), chaque moteur étant la somme des programmes qui l'utilisent.
        var engines = Read(_load, luid)?.GroupBy(x => x.Name[(x.Name.IndexOf("_phys_", StringComparison.OrdinalIgnoreCase) is >= 0 and var i ? i : 0)..]).Select(g => g.Sum(x => x.Value)).ToList();
        return new(engines is { Count: > 0 } ? Math.Clamp(engines.Max(), 0, 100) : null, Sum(_dedicated, luid) / 1048576, Sum(_shared, luid) / 1048576, mb, busy);
    }
    private double? Sum(nint c, string luid) => Read(c, luid) is { Count: > 0 } l ? l.Sum(x => x.Value) : null;
    private static List<(string Name, double Value)>? Read(nint counter, string luid)
    {
        if (counter == 0) return null; uint size = 0;
        if (PdhGetFormattedCounterArrayW(counter, FormatDouble | NoCap100, ref size, out _, null) != MoreData || size == 0) return null;
        var buf = new byte[size]; var l = new List<(string, double)>();
        fixed (byte* p = buf)
        {
            if (PdhGetFormattedCounterArrayW(counter, FormatDouble | NoCap100, ref size, out uint n, p) != 0) return null; var items = (Item*)p;
            for (uint i = 0; i < n; i++) { if (items[i].Status > 1) continue; var name = new string(items[i].Name); if (name.Contains(luid, StringComparison.OrdinalIgnoreCase)) l.Add((name, items[i].Value)); }
        }
        return l;
    }
    public void Dispose() { if (_query != 0) PdhCloseQuery(_query); }
}

/// <summary>
/// Repère la compilation de shaders par la croissance des caches DirectX et AMD sur le disque. C'est un indice, pas une mesure exacte :
/// un jeu qui utilise son propre cache n'est pas vu.
/// </summary>
public sealed class ShaderCacheWatcher(IReadOnlyList<string>? folders = null)
{
    private readonly IReadOnlyList<string> _folders = folders ?? DefaultFolders(); private long _last = -1; private DateTime _next = DateTime.MinValue; private (double, bool) _value;
    private static string[] DefaultFolders()
    {
        var local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        return [Path.Combine(local, "D3DSCache"), Path.Combine(local, "AMD", "DxCache"), Path.Combine(local, "AMD", "DxcCache"), Path.Combine(local, "AMD", "VkCache"), Path.Combine(local, "NVIDIA", "DXCache")];
    }
    public (double Mb, bool Compiling) Sample(bool force = false)
    {
        if (!force && DateTime.UtcNow < _next) return _value; _next = DateTime.UtcNow.AddSeconds(3); long total = 0;
        foreach (var d in _folders.Where(Directory.Exists))
            foreach (var f in new DirectoryInfo(d).EnumerateFiles("*", new EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = true })) try { total += f.Length; } catch (IOException) { }
        bool busy = _last >= 0 && total - _last > 64 * 1024; _last = total; return _value = (total / 1048576.0, busy);
    }
}

public sealed record Advice(Upscaler Upscaler, string Quality, double Ratio, int RenderW, int RenderH, int FpsLimit, double? CostMs, bool Measured, IReadOnlyList<string> Reasons);

/// <summary>Conseils de réglage. Utilise la mesure faite sur ce PC ; sinon une estimation publiée, clairement signalée.</summary>
public static class Advisor
{
    // FSR 4 INT8 Lite en 1080p sur 780M, mesures de tiers : 3,2 ms (Performance) à 5,2 ms (Balanced). Valeur prudente retenue.
    private const double Published780mFsr4Ms1080 = 5.2; private const double MaxShare = 0.25;

    public static Advice Recommend(GpuInfo gpu, int width, int height, int targetFps, int refreshHz, IReadOnlyCollection<TranslationProof> proofs)
    {
        if (targetFps < 20) targetFps = 20; double budget = 1000.0 / targetFps, pixels = (double)width * height; var why = new List<string>();
        double? Cost(Upscaler u) => proofs.Where(p => p.Success && p.Upscaler == u && p.Gpu == gpu.Name && p.Driver == gpu.Driver && p.OutputHeight > 0).MaxBy(p => p.Date) is { } p && p.Output.Split('x') is [var w, var h] ? p.GpuMs * pixels / (double.Parse(w) * double.Parse(h)) : null;

        var (quality, ratio) = !gpu.IsApu ? ("Qualité", 1.5) : (height, targetFps) switch { ( > 1080, _) => ("Ultra Performance", 3.0), ( > 800, >= 50) => ("Performance", 2.0), ( > 800, _) => ("Équilibré", 1.7), (_, >= 50) => ("Équilibré", 1.7), _ => ("Qualité", 1.5) };
        double? measured = Cost(Upscaler.Fsr4Lite); double? cost = measured ?? (gpu.Arch == GpuArch.Rdna3Apu ? Published780mFsr4Ms1080 * pixels / (1920 * 1080) : null);
        Upscaler up; bool fsr4Failed = proofs.Where(p => p.Upscaler == Upscaler.Fsr4Lite && p.Gpu == gpu.Name && p.Driver == gpu.Driver).MaxBy(p => p.Date) is { Success: false };
        if (fsr4Failed) { up = Upscaler.Fsr31; cost = Cost(up); measured = cost; why.Add("FSR 4 a échoué à l'essai sur ce PC : FSR 3.1 conseillé."); }
        else if (cost is null) { up = Upscaler.Fsr31; why.Add("FSR 4 n'a pas été mesuré sur cette carte : FSR 3.1, plus léger, par prudence. Lance l'essai pour affiner."); }
        else if (cost <= budget * MaxShare) { up = Upscaler.Fsr4Lite; why.Add($"FSR 4 prend {(measured is null ? "environ " : "")}{cost:0.0} ms sur les {budget:0.0} ms d'une image : acceptable, et l'image est plus nette."); }
        else { up = Upscaler.Fsr31; why.Add($"FSR 4 prendrait {(measured is null ? "environ " : "")}{cost:0.0} ms sur les {budget:0.0} ms d'une image, c'est trop : FSR 3.1 est plus léger."); if (Cost(up) is { } c) { cost = c; measured = c; } }
        if (measured is null && cost is not null) why.Add("Chiffre tiré de mesures publiées par d'autres joueurs, pas de ton PC.");

        // Une limite stable sous la fréquence de l'écran donne une cadence plus régulière qu'un nombre d'images variable.
        int cap = refreshHz >= 40 ? Math.Min(targetFps, refreshHz > 60 ? refreshHz - 3 : refreshHz) : targetFps; why.Add($"Limite à {cap} images par seconde : cadence plus régulière, et moins de chaleur donc une puce plus stable.");
        if (gpu.IsApu && height > 1080) why.Add("Au-dessus de 1080p, une puce intégrée manque surtout de débit mémoire : passe l'écran du jeu en 1080p si possible.");
        if (gpu.IsApu) why.Add("Mémoire partagée avec le processeur : deux barrettes de RAM (double canal) comptent plus que n'importe quel réglage.");
        return new(up, quality, ratio, (int)Math.Round(width / ratio), (int)Math.Round(height / ratio), cap, cost, measured is not null, why);
    }
}
