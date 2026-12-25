using System.Diagnostics;
using Xunit.Abstractions;

namespace NvidiaBridge.Tests;

public class WindowsTests(ITestOutputHelper o)
{
    [WindowsFact] public void Signature_reelle_puis_falsifiee()
    {
        var v = new WindowsSignatureVerifier(); var exe = Environment.ProcessPath is { } p && Path.GetFileName(p).Equals("dotnet.exe", StringComparison.OrdinalIgnoreCase) ? p : @"C:\Program Files\dotnet\dotnet.exe"; var s = v.Verify(exe); o.WriteLine($"{exe} : {s}"); Assert.True(s.Valid); Assert.True(s.Signer is ".NET" || s.Signer?.Contains("Microsoft") == true, $"Signataire inattendu : {s.Signer}"); // Microsoft signe .NET au nom « .NET »
        using var t = new TempDir(); var b = File.ReadAllBytes(exe); b[b.Length / 2] ^= 0xFF; Assert.False(v.Verify(t.Write("dotnet.exe", b)).Valid); Assert.Equal("Aucune signature", v.Verify(Path.Combine(AppContext.BaseDirectory, "nvbridge-probe.exe")).Detail);
    }
    [WindowsFact] public async Task La_sonde_lit_les_cartes() { var g = await new Probe(Path.Combine(AppContext.BaseDirectory, "nvbridge-probe.exe")).CapsAsync(); foreach (var x in g) o.WriteLine(x.ToString()); Assert.NotEmpty(g); Assert.All(g, x => Assert.True(x.D3d12)); }
    [WindowsFact] public void Compteurs_Windows_sans_plantage()
    {
        if (!OperatingSystem.IsWindows()) return; using var m = new PerfMonitor(); m.Sample("0x00000000_0x00000000"); Thread.Sleep(300); var s = m.Sample(""); o.WriteLine(s.ToString()); Assert.True(s.GpuPercent is null or (>= 0 and <= 100));
    }
    [WindowsFact] public void DirectML_repond_ou_explique_son_refus()
    {
        using var b = new OnnxBackend(Path.Combine(AppContext.BaseDirectory, "modeles", "charge.onnx"), new GpuInfo { Name = "forcée", VendorId = 0x1002, Index = 0 }); var r = b.Run(new(64, 64, new float[3 * 64 * 64]), 2); o.WriteLine($"{r.Device} — {b.FallbackReason}"); Assert.True(b.FallbackReason is null || b.Device == "Processeur");
    }

    [E2EFact] public async Task Traduction_DLSS_de_bout_en_bout()
    {
        using var app = new TempDir(); using var jeu = new TempDir(); var probe = Path.Combine(AppContext.BaseDirectory, "nvbridge-probe.exe"); var b = new Bridge(new(app.Path), probe);
        using (var http = new HttpClient()) await b.OptiScaler.DownloadAsync(http); Assert.Equal(OptiScalerEngine.Version, b.OptiScaler.InstalledVersion); await b.DetectGpuAsync();

        // 1. Essais isolés : l'image doit être meilleure ET le bon moteur doit avoir tourné.
        foreach (var u in new[] { Upscaler.Xess, Upscaler.Fsr22 }) { var p = await b.ProveAsync(u, 640, 360); o.WriteLine($"{u} : {p}"); Assert.True(p.Success, p.Error); Assert.True(p.PsnrEngine > p.PsnrBilinear + 2); }
        // Sans vraie carte, OptiScaler 0.9.5 plante avec FSR 3.1 : l'échec doit être annoncé, jamais caché. Avec une vraie carte, il doit réussir.
        foreach (var u in new[] { Upscaler.Fsr31, Upscaler.Fsr4Lite }) { var p = await b.ProveAsync(u, 640, 360); o.WriteLine($"{u} : {p}"); if (b.Gpu!.Software) { Assert.False(p.Success); Assert.NotNull(p.Error); } }

        // 2. Cycle complet dans un « jeu » : la sonde joue le rôle du jeu.
        var exe = jeu["MonJeu.exe"]; File.Copy(probe, exe); jeu.Write("nvngx_dlss.dll", FakePe.Make([], new(310, 1, 0, 0), dll: true)); jeu.Write("dxgi.dll", FakePe.Make([], dll: true)); File.Delete(jeu["dxgi.dll"]); jeu.Write("libxess.dll", "fichier d'origine du jeu"); var before = jeu.Snapshot();
        var a = b.Analyze(GameScanner.Manual(jeu.Path)); Assert.Equal(exe, a.ExePath); Assert.True(a.HasDlss); Assert.Equal(ApiEvidence.Import, a.Dx12); Assert.Null(b.WhyNotInstallable(a));
        int Play() { using var p = Process.Start(new ProcessStartInfo(exe, "--ngx-test --warp --width 640 --height 360 --frames 24") { WorkingDirectory = jeu.Path, RedirectStandardOutput = true, UseShellExecute = false })!; p.StandardOutput.ReadToEnd(); p.WaitForExit(); return p.ExitCode; }
        Assert.Equal(2, Play()); // sans moteur : aucune interface DLSS
        for (int tour = 0; tour < 2; tour++) // activer, jouer, restaurer… deux fois
        {
            b.Enable(a, new() { GameId = a.Game.Id, Upscaler = Upscaler.Xess }); Assert.Equal(0, Play());
            var proof = InGameProof.Read(jeu.Path)!; Assert.True(proof.DlssCalled); Assert.Equal("xess", proof.Upscaler); Assert.Contains("DLSS Super Resolution", File.ReadAllText(b.WriteReport(a)));
            var m = b.Disable(a.Game.Id)!; Assert.Empty(m.Conflicts); foreach (var d in jeu.Snapshot().Except(before).Concat(before.Except(jeu.Snapshot()))) o.WriteLine($"différence : {d}"); Assert.Equal(before, jeu.Snapshot());
        }
    }
}
