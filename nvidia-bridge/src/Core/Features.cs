namespace NvidiaBridge;

public enum Feature { SuperResolution, FrameGeneration, MultiFrameGeneration, RayReconstruction, NeuralRendering, Fsr, Xess }
/// <summary>Les quatre catégories demandées, jamais mélangées.</summary>
public enum Support { Natif, Traduction, Alternative, Impossible }
/// <summary>Ce qui permet de l'affirmer. Seul <see cref="Demontre"/> signifie « vu fonctionner sur ce PC ».</summary>
public enum Evidence { Demontre, Documente, NonVerifie, Echec }

public sealed record FeatureStatus(Feature Feature, Support Support, Evidence Evidence, string Explanation)
{
    public string Name => Feature switch
    {
        Feature.SuperResolution => "DLSS Super Resolution", Feature.FrameGeneration => "DLSS Frame Generation", Feature.MultiFrameGeneration => "DLSS Multi Frame Generation", Feature.RayReconstruction => "DLSS Ray Reconstruction",
        Feature.NeuralRendering => "DLSS Neural Rendering", Feature.Fsr => "AMD FSR", _ => "Intel XeSS"
    };
    public string SupportLabel => Support switch { Support.Natif => "Pris en charge", Support.Traduction => "Par traduction", Support.Alternative => "Autre solution", _ => "Impossible" };
    public string EvidenceLabel => Evidence switch { Evidence.Demontre => "Démontré sur ce PC", Evidence.Documente => "Documenté, pas encore testé ici", Evidence.Echec => "Échec du test sur ce PC", _ => "Non vérifié" };
}

/// <summary>Verdicts pour une carte. Règle : aucune fonction n'est dite « démontrée » sans un essai réussi sur cette carte.</summary>
public static class CapabilityEvaluator
{
    public static List<FeatureStatus> Evaluate(GpuInfo gpu, IReadOnlyCollection<TranslationProof> proofs)
    {
        // Un essai vaut pour la carte ET le pilote avec lesquels il a été fait.
        var mine = proofs.Where(p => p.Gpu == gpu.Name && p.Driver == gpu.Driver).GroupBy(p => p.Upscaler).Select(g => g.MaxBy(p => p.Date)!).ToList(); var ok = mine.Where(p => p.Success).ToList();
        bool rtx = gpu.Arch is GpuArch.Rtx2030 or GpuArch.Rtx40Plus, rtx40 = gpu.Arch == GpuArch.Rtx40Plus;
        var l = new List<FeatureStatus>();
        void Add(Feature f, Support s, Evidence e, string t) => l.Add(new(f, s, e, t));

        if (gpu.Vendor == GpuVendor.Logiciel || !gpu.D3d12)
        {
            string why = gpu.Vendor == GpuVendor.Logiciel ? "Aucune vraie carte graphique : rendu logiciel, beaucoup trop lent pour jouer." : "Direct3D 12 indisponible sur cette carte.";
            foreach (var f in Enum.GetValues<Feature>()) Add(f, Support.Impossible, Evidence.Documente, why); return l;
        }

        if (rtx) Add(Feature.SuperResolution, Support.Natif, Evidence.Documente, "Carte RTX : utilise DLSS directement, NVIDIA Bridge est inutile.");
        else if (ok.Count > 0) Add(Feature.SuperResolution, Support.Traduction, Evidence.Demontre, $"Essai réussi avec {string.Join(", ", ok.Select(p => $"{Labels.Of(p.Upscaler)} ({p.GpuMs:0.0} ms en {p.Output})"))}. Chaque jeu reste à vérifier.");
        else if (mine.Count > 0) Add(Feature.SuperResolution, Support.Traduction, Evidence.Echec, $"Dernier essai raté : {mine.MaxBy(p => p.Date)!.Error}");
        else Add(Feature.SuperResolution, Support.Traduction, Evidence.Documente, "L'appel DLSS du jeu est traduit vers FSR ou XeSS par OptiScaler. Lance l'essai pour le vérifier sur ta carte.");

        if (rtx40) Add(Feature.FrameGeneration, Support.Natif, Evidence.Documente, "Prise en charge par la carte.");
        else Add(Feature.FrameGeneration, Support.Traduction, Evidence.Documente, "Traduite vers FSR Frame Generation, seulement dans les jeux DirectX 12 avec Streamline 2. Ajoute de la latence : à réserver aux jeux qui tournent déjà à 45-60 images par seconde.");
        Add(Feature.MultiFrameGeneration, rtx40 ? Support.Natif : Support.Alternative, Evidence.Documente, rtx40 ? "Réservée aux RTX 50, selon le jeu." : "Pas de traduction x3 / x4 ici. Autre solution : la génération d'images de NexHub, qui travaille en dehors du jeu.");

        if (rtx) Add(Feature.RayReconstruction, Support.Natif, Evidence.Documente, "Prise en charge par la carte.");
        else Add(Feature.RayReconstruction, Support.Impossible, Evidence.Documente, "OptiScaler 0.9.5 n'a aucun débruiteur équivalent hors NVIDIA. Désactive cette option dans le jeu." + (gpu.Arch is GpuArch.Rdna3 or GpuArch.Rdna4 ? " NeuralHub, un outil tiers, l'annonce pour les cartes dédiées RX 7000 et 9000." : ""));

        Add(Feature.NeuralRendering, rtx40 ? Support.Natif : gpu.Arch is GpuArch.Rdna3 or GpuArch.Rdna4 or GpuArch.Rdna2 || rtx ? Support.Alternative : gpu.IsApu ? Support.Alternative : Support.Impossible, Evidence.NonVerifie,
            rtx40 ? "Selon le jeu et le pilote." : gpu.IsApu
                ? "Pas utilisable en temps réel sur une puce intégrée : des tiers mesurent 55 à 110 ms par image en très basse définition, alors qu'une image à 30 images par seconde dure 33 ms. Autre solution fournie : traitement d'images hors jeu avec DirectML."
                : "Seulement avec un outil tiers expérimental (NeuralHub), que NVIDIA Bridge n'installe pas. Autre solution fournie : traitement d'images hors jeu avec DirectML.");

        var fsr4 = ok.Any(p => p.Upscaler == Upscaler.Fsr4Lite);
        Add(Feature.Fsr, Support.Natif, fsr4 || ok.Any(p => p.Upscaler is Upscaler.Fsr31 or Upscaler.Fsr22) ? Evidence.Demontre : Evidence.Documente, gpu.Arch switch
        {
            GpuArch.Rdna4 => "FSR 4 complet (FP8).", GpuArch.Rdna3 => "FSR 3.1, et FSR 4 en version INT8.",
            GpuArch.Rdna3Apu => "FSR 3.1. FSR 4 seulement en version allégée INT8 Lite, activée par OptiScaler et non officielle sur cette puce.",
            GpuArch.Rdna35Apu or GpuArch.Rdna2Apu => "FSR 3.1, et FSR 4 en version allégée INT8 Lite.", _ => "FSR 3.1."
        });
        Add(Feature.Xess, Support.Natif, ok.Any(p => p.Upscaler == Upscaler.Xess) ? Evidence.Demontre : Evidence.Documente, "Version compatible toutes marques (plus lente que sur Intel Arc).");
        return l;
    }

    /// <summary>Même verdicts, restreints à ce que CE jeu propose.</summary>
    public static List<FeatureStatus> ForGame(GpuInfo gpu, IReadOnlyCollection<TranslationProof> proofs, GameAnalysis a, InGameProof? inGame)
    {
        var all = Evaluate(gpu, proofs).ToDictionary(f => f.Feature); var l = new List<FeatureStatus>();
        FeatureStatus Block(Feature f, string why) => all[f] with { Support = Support.Impossible, Evidence = Evidence.Documente, Explanation = why };
        string? wall = a.AntiCheats.Count > 0 ? $"Bloqué : anti-triche ({string.Join(", ", a.AntiCheats)})." : a.ExePath is null ? "Programme du jeu non trouvé." : !a.Is64 ? "Jeu 32 bits." : null;
        void Add(Feature f, bool present, string missing) { if (!present) l.Add(Block(f, missing)); else if (wall is not null && all[f].Support == Support.Traduction) l.Add(Block(f, wall)); else l.Add(all[f]); }

        bool upscalable = a.HasDlss || a.HasFsr || a.HasXess;
        Add(Feature.SuperResolution, upscalable, "Ce jeu ne contient ni DLSS, ni FSR, ni XeSS dans ses fichiers : rien à traduire.");
        if (l[^1] is { Support: Support.Traduction } sr)
        {
            if (inGame is { DlssCalled: true }) l[^1] = sr with { Evidence = Evidence.Demontre, Explanation = $"Vu dans ce jeu le {inGame.Date:dd/MM/yyyy à HH:mm} : le jeu a appelé la traduction (moteur utilisé : {inGame.EngineLabel})." };
            else if (inGame is { Loaded: true }) l[^1] = sr with { Evidence = Evidence.NonVerifie, Explanation = "Le moteur s'est chargé, mais le jeu n'a pas encore demandé DLSS. Active DLSS, FSR ou XeSS dans les options graphiques du jeu." };
            else l[^1] = sr with { Evidence = sr.Evidence == Evidence.Echec ? Evidence.Echec : Evidence.NonVerifie, Explanation = (a.HasDlss ? "Ce jeu contient DLSS. " : "Ce jeu contient FSR ou XeSS, que le moteur peut intercepter. ") + (sr.Evidence == Evidence.Demontre ? "La traduction marche sur ta carte, mais pas encore vérifiée dans ce jeu." : sr.Explanation) };
        }
        Add(Feature.FrameGeneration, a.HasDlssG, "Ce jeu ne contient pas DLSS Frame Generation.");
        if (l[^1].Support == Support.Traduction && !FrameGenPossible(a, out var why2)) l[^1] = Block(Feature.FrameGeneration, why2);
        Add(Feature.RayReconstruction, a.HasDlssD, "Ce jeu ne contient pas DLSS Ray Reconstruction.");
        Add(Feature.NeuralRendering, a.HasDlssNr, "Ce jeu ne contient pas DLSS Neural Rendering.");
        return l;
    }

    public static bool FrameGenPossible(GameAnalysis a, out string why)
    {
        why = !a.HasDlssG ? "Ce jeu ne contient pas DLSS Frame Generation." : a.Dx12 == ApiEvidence.Absente ? "DirectX 12 est nécessaire." : a.Streamline is { Major: < 2 } v ? $"Ce jeu utilise Streamline {v.Major}.{v.Minor} ; la traduction exige la version 2." : "";
        return why.Length == 0;
    }
}
