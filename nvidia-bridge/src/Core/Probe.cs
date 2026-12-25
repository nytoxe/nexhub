using System.Diagnostics;
using System.Globalization;
using System.Text;
using System.Text.Json;

namespace NvidiaBridge;

public sealed record ProbeStage(string Stage, bool Ok, JsonElement Data)
{
    public string? Text(string name) => Data.TryGetProperty(name, out var v) ? v.ToString() : null;
    public double? Number(string name) => Data.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.Number ? v.GetDouble() : null;
}

/// <summary>Résultat d'un essai réel « appel DLSS → moteur » sur cette carte.</summary>
public sealed record TranslationProof
{
    public DateTime Date { get; init; } = DateTime.Now;
    public string Gpu { get; init; } = "";
    public string Driver { get; init; } = "";
    public string Engine { get; init; } = "";
    public Upscaler Upscaler { get; init; }
    public bool Success { get; init; }
    public string? Error { get; init; }
    public string LastStage { get; init; } = "";
    public string Render { get; init; } = "";
    public string Output { get; init; } = "";
    public double GpuMs { get; init; }
    public double PsnrEngine { get; init; }
    public double PsnrBilinear { get; init; }
    public string? ImagesDir { get; init; }
    public int OutputHeight => Output.Split('x') is [_, var h] && int.TryParse(h, out int v) ? v : 0;
}

/// <summary>Pilote nvbridge-probe.exe. Un plantage du moteur ou du pilote n'atteint jamais l'application.</summary>
public sealed class Probe(string exe)
{
    public string ExePath { get; } = exe;
    public bool Available => OperatingSystem.IsWindows() && File.Exists(ExePath);

    public static List<ProbeStage> Parse(string output)
    {
        var l = new List<ProbeStage>();
        foreach (var line in output.Split('\n'))
        {
            var t = line.Trim(); if (!t.StartsWith('{')) continue; // les moteurs écrivent aussi dans la console
            try { using var d = JsonDocument.Parse(t); if (d.RootElement.TryGetProperty("stage", out var s) && d.RootElement.TryGetProperty("ok", out var ok)) l.Add(new(s.GetString() ?? "", ok.GetBoolean(), d.RootElement.Clone())); }
            catch (JsonException) { }
        }
        return l;
    }

    public async Task<List<GpuInfo>> CapsAsync(CancellationToken ct = default)
    {
        if (!Available) throw new BridgeException("La sonde graphique est introuvable. Réinstalle NVIDIA Bridge.");
        var (stages, _) = await RunAsync(ExePath, ["--caps"], Path.GetDirectoryName(ExePath)!, TimeSpan.FromSeconds(30), ct);
        var gpus = ReadGpus(stages);
        return gpus.Count > 0 ? gpus : throw new BridgeException(stages.LastOrDefault(s => !s.Ok)?.Text("error") ?? "La sonde graphique n'a rien renvoyé.");
    }
    // Certaines machines exposent la carte logicielle de Microsoft (0x1414) sans la marquer comme telle.
    public static List<GpuInfo> ReadGpus(IEnumerable<ProbeStage> stages) => stages.Where(s => s.Stage == "adapter").Select(s => s.Data.Deserialize<GpuInfo>(Json.Options)!).Select(g => g.VendorId == 0x1414 ? g with { Software = true } : g).ToList();

    /// <summary>Lance l'essai DLSS dans un dossier où le moteur a été installé comme dans un jeu.</summary>
    public async Task<TranslationProof> TestAsync(string sandbox, GpuInfo gpu, string engine, Upscaler upscaler, int width, int height, double ratio, CancellationToken ct = default)
    {
        var exe = Path.Combine(sandbox, Path.GetFileName(ExePath)); File.Copy(ExePath, exe, true);
        var images = Path.Combine(sandbox, "images"); if (Directory.Exists(images)) Directory.Delete(images, true);
        string[] args = ["--ngx-test", .. gpu.Software ? new[] { "--warp" } : ["--adapter", gpu.Index.ToString()], "--width", $"{width}", "--height", $"{height}", "--ratio", ratio.ToString(CultureInfo.InvariantCulture), "--dump", images];
        var (stages, code) = await RunAsync(exe, args, sandbox, TimeSpan.FromMinutes(3), ct);
        return BuildProof(stages, code, gpu, engine, upscaler) with { ImagesDir = Directory.Exists(images) ? images : null };
    }

    public static TranslationProof BuildProof(List<ProbeStage> stages, int exitCode, GpuInfo gpu, string engine, Upscaler upscaler)
    {
        ProbeStage? S(string n) => stages.LastOrDefault(s => s.Stage == n);
        bool ok = exitCode == 0 && S("done") is { Ok: true } && S("quality") is { Ok: true };
        var last = stages.LastOrDefault(s => s.Stage is not ("done" or "crash"))?.Stage ?? "aucune";
        string? error = ok ? null : stages.LastOrDefault(s => !s.Ok && s.Text("error") is not null)?.Text("error") ?? $"Le programme d'essai s'est arrêté après l'étape « {last} » (code {exitCode}).";
        return new TranslationProof
        {
            Gpu = gpu.Name, Driver = gpu.Driver, Engine = engine, Upscaler = upscaler, Success = ok, Error = error, LastStage = last,
            Render = S("create")?.Text("render") ?? "", Output = S("create")?.Text("output") ?? "", GpuMs = S("evaluate")?.Number("gpuMs") ?? 0,
            PsnrEngine = S("quality")?.Number("psnrEngine") ?? 0, PsnrBilinear = S("quality")?.Number("psnrBilinear") ?? 0
        };
    }

    private static async Task<(List<ProbeStage>, int)> RunAsync(string exe, IEnumerable<string> args, string cwd, TimeSpan timeout, CancellationToken ct)
    {
        var psi = new ProcessStartInfo(exe, args) { WorkingDirectory = cwd, UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true, StandardOutputEncoding = Encoding.UTF8 };
        using var p = Process.Start(psi) ?? throw new BridgeException("La sonde graphique n'a pas pu démarrer (antivirus ?).");
        var stdout = p.StandardOutput.ReadToEndAsync(CancellationToken.None); var stderr = p.StandardError.ReadToEndAsync(CancellationToken.None);
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct); cts.CancelAfter(timeout);
        try { await p.WaitForExitAsync(cts.Token); }
        catch (OperationCanceledException) { p.Kill(true); await p.WaitForExitAsync(CancellationToken.None); if (ct.IsCancellationRequested) throw; Log.Warn("Sonde arrêtée : délai dépassé."); }
        await stderr; var text = await stdout; Log.Info($"Sonde (code {p.ExitCode}) :{Environment.NewLine}{text.Trim()}");
        return (Parse(text), p.ExitCode);
    }
}
