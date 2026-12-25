using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;
using SharpCompress.Archives;

namespace NvidiaBridge;

/// <summary>Un moteur de compatibilité remplaçable. En ajouter un = implémenter cette interface et l'enregistrer dans <see cref="Bridge.Engines"/>.</summary>
public interface ICompatEngine
{
    string Id { get; }
    string Name { get; }
    /// <summary>Version installée sur ce PC, null si absente.</summary>
    string? InstalledVersion { get; }
    /// <summary>true si NVIDIA Bridge peut l'installer dans un jeu ; false s'il est seulement détecté (licence fermée).</summary>
    bool CanInstall { get; }
    string Homepage { get; }
    string Notice { get; }
}

public interface IGameEngine : ICompatEngine
{
    (List<InstallItem> Items, string Proxy) Plan(GameProfile profile, GpuArch arch, string exeDir);
    IReadOnlyList<string> GeneratedFiles { get; }
}

/// <summary>
/// OptiScaler (GPL-3.0) : reçoit les appels DLSS du jeu et y répond avec FSR ou XeSS. Programme séparé, téléchargé depuis sa page GitHub
/// officielle. La version et son SHA-256 sont figés dans le code : c'est exactement celle que nos tests automatiques font tourner.
/// </summary>
public sealed class OptiScalerEngine(AppPaths paths) : IGameEngine
{
    public const string Version = "0.9.5";
    internal const string Url = "https://github.com/optiscaler/OptiScaler/releases/download/v0.9.5/Optiscaler_0.9.5-final.20261116.7z";
    internal const string Sha256 = "77e3ed76bed04e1fb32bacb5a72799ff172f3da22ed5231c0cf3e84fe6761662";
    public static readonly string[] ProxyNames = ["dxgi.dll", "winmm.dll", "version.dll", "dbghelp.dll", "d3d12.dll", "wininet.dll", "winhttp.dll"];
    public const string LogFile = "OptiScaler.log";
    private const string MainDll = "OptiScaler.dll", Ini = "OptiScaler.ini";

    public string Id => "optiscaler";
    public string Name => "OptiScaler";
    public string Homepage => "https://github.com/optiscaler/OptiScaler";
    public string Notice => "Logiciel libre (GPL-3.0). Ne jamais utiliser dans un jeu en ligne.";
    public bool CanInstall => InstalledVersion is not null;
    public string Dir => Path.Combine(paths.Engines, $"optiscaler-{Version}");
    public string? InstalledVersion => File.Exists(Path.Combine(Dir, ".pret")) && File.Exists(Path.Combine(Dir, MainDll)) ? Version : null;
    public IReadOnlyList<string> GeneratedFiles { get; } = [LogFile, "fakenvapi.log", "dlssg_to_fsr3.log"];

    public async Task DownloadAsync(HttpClient http, IProgress<double>? progress = null, CancellationToken ct = default)
    {
        var tmp = Path.Combine(paths.Engines, $"telechargement-{Guid.NewGuid():N}.7z");
        try
        {
            using (var r = await http.GetAsync(Url, HttpCompletionOption.ResponseHeadersRead, ct))
            {
                if (!r.IsSuccessStatusCode) throw new BridgeException($"GitHub a répondu {(int)r.StatusCode}. Réessaie plus tard.");
                long total = r.Content.Headers.ContentLength ?? 0, done = 0; var buf = new byte[1 << 17]; int n;
                await using var s = await r.Content.ReadAsStreamAsync(ct); await using var f = File.Create(tmp);
                while ((n = await s.ReadAsync(buf, ct)) > 0) { await f.WriteAsync(buf.AsMemory(0, n), ct); done += n; if (total > 0) progress?.Report((double)done / total); }
            }
            await Task.Run(() => InstallArchive(tmp), ct);
        }
        catch (HttpRequestException e) { throw new BridgeException("Téléchargement impossible : vérifie ta connexion Internet.", e); }
        finally { File.Delete(tmp); }
    }

    /// <summary>Installe l'archive officielle, refusée si son empreinte n'est pas exactement celle attendue.</summary>
    public void InstallArchive(string archive)
    {
        var sha = Hash.Sha256(archive); if (sha != Sha256) { Log.Error($"Empreinte inattendue : {sha}"); throw new BridgeException("Ce fichier n'est pas l'archive officielle attendue (empreinte SHA-256 différente). Il a été refusé."); }
        if (Directory.Exists(Dir)) Directory.Delete(Dir, true); Directory.CreateDirectory(Dir);
        using (var a = ArchiveFactory.OpenArchive(archive))
        using (var reader = a.ExtractAllEntries())
            while (reader.MoveToNextEntry())
            {
                if (reader.Entry.IsDirectory || reader.Entry.Key is not { } key) continue;
                var target = FileTransaction.Resolve(Path.GetFullPath(Dir), key); Directory.CreateDirectory(Path.GetDirectoryName(target)!);
                using var o = File.Create(target); reader.WriteEntryTo(o);
            }
        if (!File.Exists(Path.Combine(Dir, MainDll)) || !File.Exists(Path.Combine(Dir, Ini))) throw new BridgeException("Archive incomplète.");
        File.WriteAllText(Path.Combine(Dir, ".pret"), sha); Log.Info($"OptiScaler {Version} prêt ({sha})");
    }

    public (List<InstallItem> Items, string Proxy) Plan(GameProfile p, GpuArch arch, string exeDir)
    {
        if (InstalledVersion is null) throw new BridgeException("Le moteur OptiScaler n'est pas encore téléchargé (page Moteurs).");
        p.Validate();
        // Un autre mod (ReShade…) occupe peut-être déjà un nom : on prend le premier libre au lieu de l'écraser.
        var proxy = p.ProxyDll ?? ProxyNames.FirstOrDefault(n => !File.Exists(Path.Combine(exeDir, n))) ?? throw new BridgeException("Aucun nom de DLL libre dans le dossier du jeu.");
        var items = new List<InstallItem> { new(proxy, Path.Combine(Dir, MainDll)), new(Ini, null, Encoding.UTF8.GetBytes(Configure(File.ReadAllText(Path.Combine(Dir, Ini)), p, arch)), true) };
        foreach (var f in Directory.EnumerateFiles(Dir, "*", SearchOption.AllDirectories))
        {
            var rel = Path.GetRelativePath(Dir, f);
            if (rel is MainDll or Ini or ".pret" || rel.StartsWith("setup_", StringComparison.OrdinalIgnoreCase) || rel.StartsWith("!!", StringComparison.Ordinal)) continue;
            items.Add(new(rel, f, null, rel.EndsWith(".ini", StringComparison.OrdinalIgnoreCase)));
        }
        return (items, proxy);
    }

    /// <summary>Traduit un profil en réglages OptiScaler 0.9.5.</summary>
    internal static string Configure(string ini, GameProfile p, GpuArch arch)
    {
        var f = new IniFile(ini); void Set(string s, string k, string v) { if (!f.Set(s, k, v)) throw new BridgeException($"Réglage inconnu de cette version d'OptiScaler : [{s}] {k}"); }
        static string B(bool b) => b ? "true" : "false";
        Set("Upscalers", "Dx12Upscaler", p.Upscaler switch { Upscaler.Fsr22 => "fsr22", Upscaler.Xess => "xess", _ => "fsr31" });
        Set("Upscalers", "Dx11Upscaler", p.Upscaler switch { Upscaler.Fsr22 => "fsr22", Upscaler.Xess => "xess_12", Upscaler.Fsr4Lite => "fsr31_12", _ => "fsr31" });
        bool fsr4 = p.Upscaler == Upscaler.Fsr4Lite; Set("FSR", "Fsr4Update", B(fsr4)); Set("FSR", "Fsr4EnableWatermark", B(fsr4 && p.Watermark));
        // 3 = modèle Lite, le seul prévu pour les puces intégrées. Une RDNA 4 garde son modèle FP8 natif.
        if (fsr4 && arch != GpuArch.Rdna4) Set("FSR", "Fsr4ForceEnableInt8", "3");
        bool fg = p.FrameGen == FrameGenMode.DlssgVersFsr; Set("FrameGen", "Enabled", B(fg)); Set("FrameGen", "FGInput", fg ? "dlssg" : "nofg"); Set("FrameGen", "FGOutput", fg ? "fsrfg" : "nofg");
        Set("Spoofing", "Dxgi", B(p.Identity == GpuIdentity.NvidiaDansLeJeu)); Set("Spoofing", "StreamlineSpoofing", B(p.Identity != GpuIdentity.Reelle));
        Set("Framerate", "FramerateLimit", p.FpsLimit == 0 ? "auto" : p.FpsLimit.ToString("0.0", CultureInfo.InvariantCulture));
        Set("Log", "LogToFile", "true"); Set("Log", "LogLevel", "2");
        return f.ToString();
    }
}

/// <summary>NeuralHub : détecté, jamais installé ni redistribué. Sa licence interdit de l'inclure dans un autre outil.</summary>
public sealed class NeuralHubEngine : ICompatEngine
{
    public string Id => "neuralhub";
    public string Name => "NeuralHub (DLSS-NR on AMD)";
    public string Homepage => "https://github.com/danielblnc/DLSS-NR-on-AMD";
    public bool CanInstall => false;
    public string Notice => "Projet tiers à licence fermée : à installer toi-même. Radeon 780M non citée par l'auteur ; arrêt connu sur les puces intégrées lentes.";
    public string? InstalledVersion => Detect();
    private static string? Detect()
    {
        if (!OperatingSystem.IsWindows()) return null;
        foreach (var hive in new[] { Microsoft.Win32.Registry.CurrentUser, Microsoft.Win32.Registry.LocalMachine })
        {
            using var k = hive.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Uninstall");
            foreach (var n in k?.GetSubKeyNames() ?? []) { using var s = k!.OpenSubKey(n); if (s?.GetValue("DisplayName") is string d && d.Contains("NeuralHub", StringComparison.OrdinalIgnoreCase)) return s.GetValue("DisplayVersion") as string ?? "version inconnue"; }
        }
        return null;
    }
}

/// <summary>
/// Lit le journal d'OptiScaler. Indispensable : en cas de problème, il se rabat EN SILENCE sur FSR 2.1, et l'image reste correcte.
/// Sans cette lecture, on annoncerait « FSR 4 fonctionne » alors qu'un autre moteur tourne.
/// </summary>
public sealed record InGameProof(bool Loaded, bool DlssCalled, string? Upscaler, DateTime Date, IReadOnlyList<string> Errors)
{
    /// <summary>Nom lisible du moteur réellement utilisé, par exemple « FSR 4.1.2 ».</summary>
    public string EngineLabel => Upscaler switch { null => "aucun", "xess" => "XeSS", "fsr21" => "FSR 2.1", "fsr22" => "FSR 2.2", "fsr31" => FfxVersion is null ? "FSR 3.1" : $"FSR {FfxVersion}", var u => u };
    public Version? FfxVersion { get; init; }

    public static InGameProof? Read(string exeDir)
    {
        var f = Path.Combine(exeDir, OptiScalerEngine.LogFile); if (!File.Exists(f)) return null;
        try { using var r = new StreamReader(new FileStream(f, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete)); return Parse(r.ReadToEnd(), File.GetLastWriteTime(f)); }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return null; }
    }
    public static InGameProof Parse(string log, DateTime date)
    {
        string? up = null; Version? ffx = null;
        foreach (Match m in Regex.Matches(log, @"Creating new (?<new>\w+) upscaler|init successful for (?<ok>\w+), upscaler changed|(?<back>CreateFeature failed, returning to FSR 2\.1\.2)|FFX upscaler \[0\]: \D*(?<ffx>\d+\.\d+\.\d+)"))
        {
            if (m.Groups["new"].Success) up = m.Groups["new"].Value; else if (m.Groups["ok"].Success) up = m.Groups["ok"].Value; else if (m.Groups["back"].Success) up = "fsr21"; else ffx = Version.Parse(m.Groups["ffx"].Value);
        }
        return new(log.Length > 0, up is not null, up, date, [.. Regex.Matches(log, @"^\[[^\]]+\] \[E\] (.+)$", RegexOptions.Multiline).Select(m => m.Groups[1].Value.Trim()).Distinct().Take(5)]) { FfxVersion = ffx };
    }

    /// <summary>null si le moteur demandé est bien celui qui a tourné, sinon l'explication.</summary>
    public string? Mismatch(Upscaler wanted)
    {
        bool ok = wanted switch { NvidiaBridge.Upscaler.Xess => Upscaler == "xess", NvidiaBridge.Upscaler.Fsr22 => Upscaler == "fsr22", NvidiaBridge.Upscaler.Fsr31 => Upscaler == "fsr31" && (FfxVersion is null || FfxVersion.Major < 4), _ => Upscaler == "fsr31" && FfxVersion is { Major: >= 4 } };
        return ok ? null : $"{Labels.Of(wanted)} demandé, mais OptiScaler s'est rabattu sur {EngineLabel}.";
    }
}
