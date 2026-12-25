using System.Text;

namespace NvidiaBridge;

public sealed class AppState
{
    public string SteamPath { get; set; } = "";
    public string EpicManifests { get; set; } = @"C:\ProgramData\Epic\EpicGamesLauncher\Data\Manifests";
    public List<string> ManualFolders { get; set; } = [];
    public Dictionary<string, GameProfile> Profiles { get; set; } = [];
    public List<TranslationProof> Proofs { get; set; } = [];
}

/// <summary>Point d'entrée unique de l'interface : relie détection, moteurs, sauvegardes, essais et rapports.</summary>
public sealed class Bridge
{
    public AppPaths Paths { get; }
    public AppState State { get; }
    public Probe Probe { get; }
    public OptiScalerEngine OptiScaler { get; }
    public IReadOnlyList<ICompatEngine> Engines { get; }
    public FileTransaction Files { get; }
    public RuntimeStore Runtimes { get; }
    public List<BackupManifest> Recovered { get; }
    public IReadOnlyList<GpuInfo> Gpus { get; private set; } = [];
    public GpuInfo? Gpu { get; private set; }

    public Bridge(AppPaths paths, string probeExe, ISignatureVerifier? verifier = null)
    {
        Paths = paths; Log.Start(paths.Logs); State = Json.Load<AppState>(paths.StateFile) ?? new(); if (State.SteamPath.Length == 0) State.SteamPath = FindSteam();
        Probe = new(probeExe); OptiScaler = new(paths); Engines = [OptiScaler, new NeuralHubEngine()]; Files = new(paths.Backups); Runtimes = new(paths, verifier ?? new WindowsSignatureVerifier());
        Recovered = Files.RecoverInterrupted();
    }
    public void Save() => Json.Save(Paths.StateFile, State);
    private static string FindSteam() => OperatingSystem.IsWindows() && Microsoft.Win32.Registry.GetValue(@"HKEY_CURRENT_USER\Software\Valve\Steam", "SteamPath", null) is string s && s.Length > 0 ? Path.GetFullPath(s) : @"C:\Program Files (x86)\Steam";

    public async Task DetectGpuAsync(CancellationToken ct = default) { Gpus = await Probe.CapsAsync(ct); Gpu = GpuCatalog.Primary(Gpus) ?? Gpus.FirstOrDefault(); Log.Info($"Carte : {Gpu?.Name} ({Gpu?.ArchLabel}), pilote {Gpu?.Driver}"); }

    public List<Game> DetectGames()
    {
        var l = GameScanner.ScanSteam(State.SteamPath); l.AddRange(GameScanner.ScanEpic(State.EpicManifests));
        foreach (var f in State.ManualFolders) if (Directory.Exists(f)) l.Add(GameScanner.Manual(f));
        return [.. l.DistinctBy(g => g.InstallPath, StringComparer.OrdinalIgnoreCase).OrderBy(g => g.Name, StringComparer.CurrentCultureIgnoreCase)];
    }
    public GameAnalysis Analyze(Game g, CancellationToken ct = default) => GameAnalyzer.Analyze(g, State.Profiles.GetValueOrDefault(g.Id)?.ExePath, ct);

    /// <summary>Profil enregistré, ou profil créé automatiquement d'après la carte et le contenu du jeu.</summary>
    public GameProfile ProfileFor(GameAnalysis a)
    {
        if (State.Profiles.TryGetValue(a.Game.Id, out var p)) return p.Clone();
        return new() { GameId = a.Game.Id, Upscaler = Gpu is { } g ? Advisor.Recommend(g, 1920, 1080, 60, 60, State.Proofs).Upscaler : Upscaler.Fsr31, Identity = a.HasDlss || a.HasDlssG ? GpuIdentity.NvidiaDansLeJeu : GpuIdentity.Reelle };
    }
    public void SaveProfile(GameProfile p) { p.Validate(); State.Profiles[p.GameId] = p.Clone(); Save(); }

    public string? WhyNotInstallable(GameAnalysis a) =>
        a.AntiCheats.Count > 0 ? $"Anti-triche détecté ({string.Join(", ", a.AntiCheats)}). Installer un moteur ici pourrait te faire bannir : c'est bloqué." :
        a.ExePath is null ? "Programme du jeu non trouvé : choisis-le à la main." : !a.Is64 ? "Ce jeu est en 32 bits." :
        !(a.HasDlss || a.HasFsr || a.HasXess) ? "Ce jeu ne contient ni DLSS, ni FSR, ni XeSS : il n'y a rien à traduire." :
        Gpu?.Arch is GpuArch.Rtx2030 or GpuArch.Rtx40Plus ? "Ta carte RTX exécute déjà DLSS." : null;

    public BackupManifest Enable(GameAnalysis a, GameProfile p)
    {
        if (WhyNotInstallable(a) is { } no) throw new BridgeException(no);
        if (p.FrameGen != FrameGenMode.Desactive && !CapabilityEvaluator.FrameGenPossible(a, out var why)) throw new BridgeException($"Génération d'images impossible : {why}");
        var (items, proxy) = OptiScaler.Plan(p, Gpu?.Arch ?? GpuArch.Inconnue, a.ExeDir!); SaveProfile(p); Log.Info($"Activation pour {a.Game.Name} via {proxy}");
        return Files.Install(a.Game.Id, a.Game.Name, a.ExeDir!, $"{OptiScaler.Name} {OptiScalerEngine.Version} ({proxy})", items, OptiScaler.GeneratedFiles);
    }
    /// <summary>Remet le jeu dans son état d'origine. Le profil est conservé pour une réactivation en un clic.</summary>
    public BackupManifest? Disable(string gameId) => Files.Active(gameId) is { } m ? Files.Restore(m) : null;

    /// <summary>Essai réel sur cette carte, dans un dossier jetable : un faux jeu appelle DLSS et l'image produite est comparée à la vérité.</summary>
    public async Task<TranslationProof> ProveAsync(Upscaler u, int width = 1920, int height = 1080, double ratio = 2, CancellationToken ct = default)
    {
        var gpu = Gpu ?? throw new BridgeException("Aucune carte graphique détectée."); var dir = Path.Combine(Paths.Sandbox, u.ToString()); if (Directory.Exists(dir)) Directory.Delete(dir, true); Directory.CreateDirectory(dir);
        foreach (var i in OptiScaler.Plan(new() { GameId = "essai", Upscaler = u, ProxyDll = "dxgi.dll" }, gpu.Arch, dir).Items)
        { var t = FileTransaction.Resolve(dir, i.Target); Directory.CreateDirectory(Path.GetDirectoryName(t)!); if (i.Content is { } c) File.WriteAllBytes(t, c); else File.Copy(i.Source!, t); }
        var p = await Probe.TestAsync(dir, gpu, $"{OptiScaler.Name} {OptiScalerEngine.Version}", u, width, height, ratio, ct);
        if (p.Success) { var log = InGameProof.Read(dir); var bad = log is null ? "Journal du moteur absent : impossible de savoir quel moteur a tourné." : log.Mismatch(u); if (bad is not null) p = p with { Success = false, Error = bad }; }
        State.Proofs.RemoveAll(x => x.Upscaler == u && x.Gpu == p.Gpu); State.Proofs.Add(p); Save(); Log.Info($"Essai {Labels.Of(u)} : {(p.Success ? $"réussi, {p.GpuMs:0.00} ms, {p.PsnrEngine:0.0} dB contre {p.PsnrBilinear:0.0} dB" : p.Error)}"); return p;
    }

    /// <summary>Rapport de compatibilité d'un jeu, en Markdown, enregistré dans « rapports ».</summary>
    public string WriteReport(GameAnalysis a)
    {
        var sb = new StringBuilder(); var g = Gpu; string Api(ApiEvidence e) => e switch { ApiEvidence.Import => "oui", ApiEvidence.Texte => "probable (indice dans le programme)", _ => "non vu" }; var active = Files.Active(a.Game.Id);
        sb.AppendLine($"# {a.Game.Name} — rapport de compatibilité").AppendLine().AppendLine($"Créé le {DateTime.Now:dd/MM/yyyy à HH:mm} par NVIDIA Bridge.").AppendLine();
        sb.AppendLine($"- Carte : {g?.Name ?? "inconnue"} ({g?.ArchLabel}), pilote {g?.Driver}").AppendLine($"- Programme : `{a.ExePath ?? "non trouvé"}`").AppendLine($"- DirectX 12 : {Api(a.Dx12)} · DirectX 11 : {Api(a.Dx11)} · Vulkan : {Api(a.Vulkan)}").AppendLine($"- Anti-triche : {(a.AntiCheats.Count > 0 ? string.Join(", ", a.AntiCheats) : "aucun repéré (ce n'est pas une garantie)")}").AppendLine($"- Moteur installé : {active?.Engine ?? "aucun"}").AppendLine();
        if (g is not null) { sb.AppendLine("| Fonction | Verdict | Preuve | Détail |").AppendLine("|---|---|---|---|"); foreach (var f in CapabilityEvaluator.ForGame(g, State.Proofs, a, a.ExeDir is null ? null : InGameProof.Read(a.ExeDir))) sb.AppendLine($"| {f.Name} | {f.SupportLabel} | {f.EvidenceLabel} | {f.Explanation.Replace("|", "/")} |"); sb.AppendLine(); }
        sb.AppendLine("## Fichiers repérés").AppendLine(); foreach (var f in a.Files) sb.AppendLine($"- `{Path.GetRelativePath(a.Game.InstallPath, f.Path)}` — {f.Label}, version {f.Version?.ToString() ?? "inconnue"}"); if (a.Files.Count == 0) sb.AppendLine("Aucun."); foreach (var n in a.Notes) sb.AppendLine().Append($"> {n}"); sb.AppendLine();
        var path = Path.Combine(Paths.Reports, string.Concat(a.Game.Name.Select(c => char.IsLetterOrDigit(c) || c is ' ' or '-' ? c : '_')).Trim() + ".md"); File.WriteAllText(path, sb.ToString()); return path;
    }
}
