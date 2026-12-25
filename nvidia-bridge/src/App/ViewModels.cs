using System.Collections.ObjectModel;
using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Windows;
using System.Windows.Data;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Microsoft.Win32;

namespace NvidiaBridge.App;

public abstract class PageViewModel(MainViewModel main, string title) : Observable
{
    protected MainViewModel Main { get; } = main;
    protected Bridge Bridge => Main.Bridge;
    public string Title { get; } = title;
    public virtual void Enter() { }
    public virtual void Leave() { }
    protected Command Do(Func<object?, Task> run, string? busy = null, Func<bool>? can = null) => new(Main, run, can, busy);
    protected Command Do(Action<object?> run, Func<bool>? can = null) => new(Main, p => { run(p); return Task.CompletedTask; }, can);
    protected static void Open(string target) => Process.Start(new ProcessStartInfo(target) { UseShellExecute = true });
}

public sealed class MainViewModel : Observable
{
    public Bridge Bridge { get; }
    public DashboardViewModel Dashboard { get; }
    public GamesViewModel Games { get; }
    public EnginesViewModel Engines { get; }
    public NeuralViewModel Neural { get; }
    public PerfViewModel Perf { get; }
    public JournalViewModel Journal { get; }
    public PageViewModel[] Pages { get; }

    private PageViewModel _page = null!; public PageViewModel Page { get => _page; set { var old = _page; if (value is null || !Set(ref _page, value)) return; old?.Leave(); value.Enter(); Raise(nameof(PageIndex)); } }
    public int PageIndex => Array.IndexOf(Pages, _page);
    private string? _busy; public string? Busy { get => _busy; set => Set(ref _busy, value); }
    private string? _message; public string? Message { get => _message; private set => Set(ref _message, value); }
    private bool _isError; public bool IsError { get => _isError; private set => Set(ref _isError, value); }
    public System.Windows.Input.ICommand Dismiss { get; }
    /// <summary>Remplacé pendant la visite automatique, où personne ne peut répondre.</summary>
    public Func<string, bool> Confirm { get; set; } = t => MessageBox.Show(t, "NVIDIA Bridge", MessageBoxButton.OKCancel, MessageBoxImage.Question) == MessageBoxResult.OK;
    public void Show(string text, bool error = false) { IsError = error; Message = text; }

    public MainViewModel(Bridge bridge)
    {
        Bridge = bridge; Dismiss = new Command(this, _ => { Message = null; return Task.CompletedTask; });
        Pages = [Dashboard = new(this), Games = new(this), Engines = new(this), Neural = new(this), Perf = new(this), Journal = new(this)]; Page = Dashboard;
        if (bridge.Recovered.Count > 0) Show($"Une installation avait été interrompue : {string.Join(", ", bridge.Recovered.Select(m => m.GameName))} a été remis dans son état d'origine.");
    }
    public async Task StartAsync() { await Dashboard.Detect.RunAsync(); await Games.Refresh.RunAsync(); }
    public void GpuChanged() { Dashboard.Update(); Games.Update(); Perf.Update(); }
}

public sealed record Fact(string Name, string Value);

public sealed class DashboardViewModel : PageViewModel
{
    public Command Detect { get; } public Command Prove { get; }
    public DashboardViewModel(MainViewModel m) : base(m, "Tableau de bord")
    {
        Detect = Do(async _ => { await Bridge.DetectGpuAsync(); Main.GpuChanged(); }, "Lecture de la carte graphique…");
        Prove = Do(async _ =>
        {
            if (Bridge.OptiScaler.InstalledVersion is null) throw new BridgeException("Télécharge d'abord OptiScaler dans la page « Moteurs et DLL ».");
            foreach (var u in Enum.GetValues<Upscaler>()) { Main.Busy = $"Essai de {Labels.Of(u)}… Ne lance pas de jeu en même temps."; await Bridge.ProveAsync(u); Update(); }
            Main.GpuChanged(); var ok = Proofs.Count(p => p.Success); Main.Show(ok > 0 ? $"{ok} moteur(s) sur {Proofs.Count} fonctionnent sur ta carte." : "Aucun moteur n'a réussi l'essai. Le détail est ci-dessous.", ok == 0);
        }, "Préparation de l'essai…", () => Bridge.Gpu is not null);
    }
    public string GpuName => Bridge.Gpu?.Name ?? "Carte graphique non lue";
    public string GpuSubtitle => Bridge.Gpu is { } g ? g.Software ? "Rendu logiciel de Windows : aucune vraie carte graphique trouvée" : $"{g.ArchLabel} · pilote {g.Driver}" : "Appuie sur « Relire la carte »";
    public IReadOnlyList<Fact> Facts => Bridge.Gpu is not { } g ? [] :
    [
        new("Identifiant", $"{g.VendorId:X4}:{g.DeviceId:X4} rév. {g.Revision:X2}"), new("Mémoire dédiée", $"{g.DedicatedBytes / 1073741824.0:0.0} Go"), new("Mémoire partagée", $"{g.SharedBytes / 1073741824.0:0.0} Go"),
        new("Direct3D 12", g.D3d12 ? $"Niveau {g.FeatureLevel}" : "Indisponible"), new("Shader Model", g.ShaderModel ?? "Indisponible"), new("Calcul 16 bits", g.Native16bit ? "Oui" : "Non"), new("Ray tracing", g.RaytracingTier is null or "0.0" ? "Non" : $"Niveau {g.RaytracingTier}"), new("Type", g.Uma ? "Intégrée au processeur" : "Carte dédiée")
    ];
    public IReadOnlyList<FeatureStatus> Features => Bridge.Gpu is { } g ? CapabilityEvaluator.Evaluate(g, Bridge.State.Proofs) : [];
    public IReadOnlyList<ProofRow> Proofs => Bridge.Gpu is { } g ? [.. Bridge.State.Proofs.Where(p => p.Gpu == g.Name && p.Driver == g.Driver).OrderBy(p => p.Upscaler).Select(p => new ProofRow(p))] : [];
    private ProofRow? Best => Proofs.Where(p => p.Success && p.Images is not null).MaxBy(p => p.Proof.PsnrEngine);
    public ImageSource? Before => Picture("etirement.bmp"); public ImageSource? After => Picture("moteur.bmp"); public string BestName => Best?.Name ?? "";
    private ImageSource? Picture(string file)
    {
        if (Best?.Images is not { } d || !File.Exists(Path.Combine(d, file))) return null;
        var b = new BitmapImage(); b.BeginInit(); b.CacheOption = BitmapCacheOption.OnLoad; b.CreateOptions = BitmapCreateOptions.IgnoreImageCache; b.UriSource = new(Path.Combine(d, file)); b.EndInit();
        var crop = new CroppedBitmap(b, new(b.PixelWidth * 11 / 20, b.PixelHeight * 3 / 10, b.PixelWidth / 5, b.PixelHeight / 5)); crop.Freeze(); return crop;
    }
    public void Update() { foreach (var n in new[] { nameof(GpuName), nameof(GpuSubtitle), nameof(Facts), nameof(Features), nameof(Proofs), nameof(Before), nameof(After), nameof(BestName) }) Raise(n); }
    public override void Enter() => Update();
}
public sealed record ProofRow(TranslationProof Proof)
{
    public string Name => Labels.Of(Proof.Upscaler); public bool Success => Proof.Success; public string Verdict => Proof.Success ? "Réussi" : "Échec"; public string? Images => Proof.ImagesDir;
    public string Detail => Proof.Success ? $"{Proof.GpuMs:0.0} ms par image ({Proof.Render} vers {Proof.Output}). Fidélité : {Proof.PsnrEngine:0.0} dB, contre {Proof.PsnrBilinear:0.0} dB pour un simple étirement." : Proof.Error ?? "";
    public string Date => $"{Proof.Date:dd/MM/yyyy HH:mm}";
}

public sealed class GameItem(Game game) : Observable
{
    public Game Game { get; } = game;
    private GameAnalysis? _analysis; public GameAnalysis? Analysis { get => _analysis; set { Set(ref _analysis, value); Refresh(); } }
    public bool Active { get; set; }
    public string Tech => Analysis is not { } a ? "Analyse…" : string.Join(" · ", new[] { a.HasDlss ? "DLSS" : null, a.HasDlssG ? "DLSS FG" : null, a.HasDlssNr ? "DLSS NR" : null, a.HasFsr ? "FSR" : null, a.HasXess ? "XeSS" : null }.OfType<string>().DefaultIfEmpty("Aucune mise à l'échelle trouvée"));
    public string Status => Active ? "Activé" : Analysis is null ? "" : Analysis.AntiCheats.Count > 0 ? "Bloqué : anti-triche" : ""; public bool Good => Active;
    public void Refresh() { Raise(nameof(Tech)); Raise(nameof(Status)); Raise(nameof(Good)); }
}

public sealed class GamesViewModel : PageViewModel
{
    public ObservableCollection<GameItem> Items { get; } = []; public ListCollectionView View { get; }
    public Command Refresh { get; } public Command AddFolder { get; } public Command PickExe { get; } public Command Enable { get; } public Command Disable { get; } public Command SaveProfile { get; } public Command Report { get; } public Command OpenFolder { get; }
    public IReadOnlyList<Upscaler> Upscalers { get; } = Enum.GetValues<Upscaler>(); public IReadOnlyList<FrameGenMode> FrameGens { get; } = Enum.GetValues<FrameGenMode>(); public IReadOnlyList<GpuIdentity> Identities { get; } = Enum.GetValues<GpuIdentity>();
    public IReadOnlyList<string> Proxies { get; } = ["Automatique", .. OptiScalerEngine.ProxyNames]; public IReadOnlyList<int> Limits { get; } = [0, 30, 40, 45, 50, 57, 60, 72, 90, 117, 120, 141, 144];

    public GamesViewModel(MainViewModel m) : base(m, "Jeux")
    {
        View = new(Items) { Filter = o => _search.Length == 0 || ((GameItem)o).Game.Name.Contains(_search, StringComparison.CurrentCultureIgnoreCase) };
        Refresh = Do(async _ =>
        {
            var keep = Selected?.Game.Id; var games = await Task.Run(Bridge.DetectGames); Items.Clear(); foreach (var g in games) Items.Add(new(g) { Active = Bridge.Files.Active(g.Id) is not null });
            Raise(nameof(Empty)); foreach (var (i, n) in Items.ToList().Select((x, k) => (x, k))) { Main.Busy = $"Analyse des jeux… {n + 1} / {Items.Count}"; i.Analysis = await Task.Run(() => Bridge.Analyze(i.Game)); }
            Selected = Items.FirstOrDefault(i => i.Game.Id == keep) ?? Items.FirstOrDefault();
        }, "Recherche des jeux…");
        AddFolder = Do(async _ =>
        {
            var d = new OpenFolderDialog { Title = "Choisis le dossier d'un jeu" }; if (d.ShowDialog() != true) return; var g = GameScanner.Manual(d.FolderName);
            if (!Bridge.State.ManualFolders.Contains(g.InstallPath, StringComparer.OrdinalIgnoreCase)) { Bridge.State.ManualFolders.Add(g.InstallPath); Bridge.Save(); } await Refresh.RunAsync(); Selected = Items.FirstOrDefault(i => i.Game.InstallPath.Equals(g.InstallPath, StringComparison.OrdinalIgnoreCase));
        });
        PickExe = Do(async _ =>
        {
            var d = new OpenFileDialog { Title = "Choisis le programme du jeu", Filter = "Programmes|*.exe", InitialDirectory = Selected!.Game.InstallPath }; if (d.ShowDialog() != true) return;
            var root = Path.GetFullPath(Selected.Game.InstallPath) + Path.DirectorySeparatorChar; if (!Path.GetFullPath(d.FileName).StartsWith(root, StringComparison.OrdinalIgnoreCase)) throw new BridgeException("Choisis un programme situé dans le dossier du jeu.");
            Profile!.ExePath = d.FileName; Bridge.SaveProfile(Profile); var s = Selected; s.Analysis = await Task.Run(() => Bridge.Analyze(s.Game)); Update();
        }, can: () => Selected is { Active: false });
        Enable = Do(async _ =>
        {
            var (s, p) = (Selected!, Profile!.Clone());
            if (!s.Active && !Main.Confirm($"Activer la traduction pour {s.Game.Name} ?\n\nDes fichiers vont être ajoutés dans le dossier du jeu. Les fichiers d'origine sont sauvegardés et « Restaurer » les remet.\n\nFais-le seulement pour un jeu solo. Dans un jeu en ligne, un anti-triche non repéré pourrait te bannir.\n\nFerme le jeu avant de continuer.")) return;
            if (s.Active) await Task.Run(() => Bridge.Disable(s.Game.Id));
            try { await Task.Run(() => Bridge.Enable(s.Analysis!, p)); } finally { s.Active = Bridge.Files.Active(s.Game.Id) is not null; s.Refresh(); Update(); }
            Main.Show($"{s.Game.Name} est prêt. Lance le jeu, active DLSS dans ses options graphiques, puis reviens ici pour voir si la traduction a été utilisée.");
        }, "Sauvegarde puis installation…", () => Selected?.Analysis is not null && Blocked is null && Bridge.OptiScaler.InstalledVersion is not null);
        Disable = Do(async _ =>
        {
            var s = Selected!; var r = await Task.Run(() => Bridge.Disable(s.Game.Id)); s.Active = false; s.Refresh(); Update();
            Main.Show(r is { Conflicts.Count: > 0 } ? $"{s.Game.Name} est restauré, sauf : {string.Join(" ", r.Conflicts)}" : $"{s.Game.Name} est revenu à son état d'origine.", r is { Conflicts.Count: > 0 });
        }, "Restauration…", () => Selected is { Active: true });
        SaveProfile = Do(_ => { Bridge.SaveProfile(Profile!); Main.Show(Selected!.Active ? "Réglages enregistrés. Appuie sur « Réappliquer » pour les utiliser dans le jeu." : "Réglages enregistrés."); }, () => Profile is not null);
        Report = Do(_ => Open(Bridge.WriteReport(Selected!.Analysis!)), () => Selected?.Analysis is not null);
        OpenFolder = Do(_ => Open(Selected!.Analysis?.ExeDir ?? Selected.Game.InstallPath), () => Selected is not null);
    }
    private string _search = ""; public string Search { get => _search; set { if (Set(ref _search, value)) View.Refresh(); } }
    private GameItem? _selected; public GameItem? Selected { get => _selected; set { Set(ref _selected, value); Update(); } }
    public GameProfile? Profile { get; private set; }
    public string? Proxy { get => Profile?.ProxyDll ?? "Automatique"; set { if (Profile is not null && value is not null) Profile.ProxyDll = value == "Automatique" ? null : value; } }
    public bool Empty => Items.Count == 0;
    public string? Blocked => Selected?.Analysis is { } a ? Bridge.WhyNotInstallable(a) : null;
    public string? NeedEngine => Selected is not null && Blocked is null && Bridge.OptiScaler.InstalledVersion is null ? "Télécharge d'abord OptiScaler dans la page « Moteurs et DLL »." : null;
    public string EnableText => Selected is { Active: true } ? "Réappliquer" : "Activer";
    public IReadOnlyList<FeatureStatus> Features => Selected?.Analysis is { } a && Bridge.Gpu is { } g ? CapabilityEvaluator.ForGame(g, Bridge.State.Proofs, a, Selected.Active && a.ExeDir is { } d ? InGameProof.Read(d) : null) : [];
    public IReadOnlyList<Fact> Facts => Selected?.Analysis is not { } a ? [] :
    [
        new("Programme", a.ExePath is null ? "Non trouvé" : Path.GetRelativePath(a.Game.InstallPath, a.ExePath)), new("DirectX 12", Api(a.Dx12)), new("DirectX 11", Api(a.Dx11)), new("Vulkan", Api(a.Vulkan)), new("Moteur de jeu", a.Engine == GameEngine.Inconnu ? "Non reconnu" : a.Engine.ToString()),
        new("Version DLSS", a.Find("nvngx_dlss.dll")?.Version?.ToString() ?? "Aucune"), new("Streamline", a.Streamline?.ToString() ?? "Aucun"), new("Anti-triche", a.AntiCheats.Count > 0 ? string.Join(", ", a.AntiCheats) : "Aucun repéré")
    ];
    private static string Api(ApiEvidence e) => e switch { ApiEvidence.Import => "Oui", ApiEvidence.Texte => "Probable", _ => "Non vu" };
    public void Update()
    {
        Profile = Selected?.Analysis is { } a ? Bridge.ProfileFor(a) : null;
        foreach (var n in new[] { nameof(Profile), nameof(Proxy), nameof(Blocked), nameof(NeedEngine), nameof(EnableText), nameof(Features), nameof(Facts), nameof(Empty) }) Raise(n); System.Windows.Input.CommandManager.InvalidateRequerySuggested();
    }
    public override void Enter() => Update();
}

public sealed class EnginesViewModel : PageViewModel
{
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(15), DefaultRequestHeaders = { { "User-Agent", "NvidiaBridge" } } };
    public Command Download { get; } public Command ImportArchive { get; } public Command OpenHome { get; } public Command ImportDll { get; } public Command FindInGames { get; } public Command Remove { get; } public Command OpenRuntimes { get; }
    public EnginesViewModel(MainViewModel m) : base(m, "Moteurs et DLL")
    {
        Download = Do(async _ => { await Bridge.OptiScaler.DownloadAsync(Http, new Progress<double>(v => Main.Busy = $"Téléchargement d'OptiScaler… {v:P0}")); Done(); }, "Téléchargement d'OptiScaler…");
        ImportArchive = Do(async _ => { var d = new OpenFileDialog { Title = "Archive officielle d'OptiScaler", Filter = "Archive 7z|*.7z" }; if (d.ShowDialog() != true) return; await Task.Run(() => Bridge.OptiScaler.InstallArchive(d.FileName)); Done(); }, "Vérification de l'archive…");
        OpenHome = Do(p => Open(((ICompatEngine)p!).Homepage)); OpenRuntimes = Do(_ => Open(Bridge.Paths.Runtimes));
        ImportDll = Do(async _ => { var d = new OpenFileDialog { Title = "Choisis une DLL NVIDIA", Filter = "DLL DLSS|nvngx_dlss*.dll" }; if (d.ShowDialog() != true) return; var i = await Task.Run(() => Bridge.Runtimes.Import(d.FileName, d.FileName)); await LoadAsync(); Main.Show($"{i.Name} {i.Version} ajoutée : signature NVIDIA valide."); }, "Vérification de la signature…");
        FindInGames = Do(async _ =>
        {
            int ok = 0, no = 0; var have = Runtimes.Select(r => r.Sha256).ToHashSet();
            foreach (var g in Main.Games.Items.Where(i => i.Analysis is not null)) foreach (var f in g.Analysis!.Files.Where(f => RuntimeStore.Known.ContainsKey(f.Name)))
                try { if (await Task.Run(() => Hash.Sha256(f.Path)) is var h && have.Contains(h)) continue; await Task.Run(() => Bridge.Runtimes.Import(f.Path, g.Game.Name)); have.Add(h); ok++; } catch (Exception e) when (e is BridgeException or IOException or UnauthorizedAccessException) { Log.Warn(e.Message); no++; }
            await LoadAsync(); Main.Show($"{ok} DLL ajoutée(s) depuis tes jeux{(no > 0 ? $", {no} refusée(s) (voir le journal)" : "")}.");
        }, "Recherche dans tes jeux…");
        Remove = Do(async p => { Bridge.Runtimes.Remove((RuntimeInfo)p!); await LoadAsync(); });
    }
    public IReadOnlyList<ICompatEngine> Engines => Bridge.Engines; public bool Ready => Bridge.OptiScaler.InstalledVersion is not null; public string Version => OptiScalerEngine.Version;
    public string OptiStatus => Ready ? $"Version {Bridge.OptiScaler.InstalledVersion} prête" : "Pas encore téléchargé (67 Mo)";
    public ICompatEngine OptiScaler => Bridge.OptiScaler; public ICompatEngine NeuralHub => Bridge.Engines.First(e => e.Id == "neuralhub"); public string NeuralHubStatus => NeuralHub.InstalledVersion is { } v ? $"Détecté sur ce PC ({v})" : "Non installé";
    public IReadOnlyList<RuntimeInfo> Runtimes { get; private set; } = []; public bool NoRuntime => Runtimes.Count == 0;
    private void Done() { Raise(nameof(Ready)); Raise(nameof(OptiStatus)); Main.Games.Update(); Main.Show("OptiScaler est prêt. Lance maintenant l'essai depuis le tableau de bord."); }
    private async Task LoadAsync() { Runtimes = await Task.Run(Bridge.Runtimes.List); Raise(nameof(Runtimes)); Raise(nameof(NoRuntime)); }
    public override async void Enter() { try { await LoadAsync(); } catch (Exception e) { Log.Error("Bibliothèque de DLL illisible", e); } }
}

public sealed class NeuralViewModel : PageViewModel
{
    public Command PickImage { get; } public Command Run { get; } public Command Bench { get; } public Command SaveImage { get; } public Command OpenModels { get; }
    public NeuralViewModel(MainViewModel m) : base(m, "Image neuronale")
    {
        PickImage = Do(_ => { var d = new OpenFileDialog { Title = "Choisis une capture de jeu", Filter = "Images|*.png;*.jpg;*.jpeg;*.bmp" }; if (d.ShowDialog() == true) Load(d.FileName); });
        Run = Do(async _ =>
        {
            var (src, gpu, mod) = (_pixels!, UseGpu ? Bridge.Gpu : null, Model!.File); var (r, why) = await Task.Run(() => { using var b = new OnnxBackend(mod, gpu); return (b.Run(src), b.FallbackReason); });
            After = ToBitmap(r.Image); Raise(nameof(After)); Result = $"{r.MedianMs:0} ms sur : {r.Device}.{(UseGpu && why is not null ? $" Carte graphique non utilisée : {why}" : "")}"; Raise(nameof(Result));
        }, "Calcul…", () => _pixels is not null && Model is not null);
        Bench = Do(async _ =>
        {
            var gpu = UseGpu ? Bridge.Gpu : null; var mod = Models.FirstOrDefault(x => x.BuiltIn && Path.GetFileName(x.File) == "charge.onnx") ?? throw new BridgeException("Modèle de mesure absent.");
            var (r, why) = await Task.Run(() => { using var b = new OnnxBackend(mod.File, gpu); return (b.Run(new(960, 540, new float[3 * 960 * 540]), 10), b.FallbackReason); });
            Result = $"Réseau d'essai de 8 couches en 960 x 540 : {r.MedianMs:0.0} ms sur {r.Device}. À 30 images par seconde, le jeu et le calcul doivent tenir ensemble dans 33 ms. DLSS Neural Rendering demande bien plus de calcul que ce petit réseau.{(UseGpu && why is not null ? $" Carte graphique non utilisée : {why}" : "")}"; Raise(nameof(Result));
        }, "Mesure de vitesse…");
        SaveImage = Do(_ => { var d = new SaveFileDialog { Filter = "PNG|*.png", FileName = "resultat.png" }; if (d.ShowDialog() != true) return; using var f = File.Create(d.FileName); var e = new PngBitmapEncoder(); e.Frames.Add(BitmapFrame.Create((BitmapSource)After!)); e.Save(f); Main.Show("Image enregistrée."); }, () => After is not null);
        OpenModels = Do(_ => Open(Bridge.Paths.Models));
    }
    private NeuralImage? _pixels; public ImageSource? Before { get; private set; } public ImageSource? After { get; private set; } public string? Result { get; private set; } public bool UseGpu { get; set; } = true;
    public IReadOnlyList<NeuralModel> Models { get; private set; } = []; public NeuralModel? Model { get; set; }
    private void Load(string file)
    {
        BitmapSource b; try { var i = new BitmapImage(); i.BeginInit(); i.CacheOption = BitmapCacheOption.OnLoad; i.UriSource = new(file); i.EndInit(); b = new FormatConvertedBitmap(i, PixelFormats.Bgra32, null, 0); } catch (Exception e) when (e is NotSupportedException or FileFormatException or IOException) { throw new BridgeException("Image illisible.", e); }
        if (b.PixelWidth > 3840 || b.PixelHeight > 2160) throw new BridgeException("Image trop grande : 3840 x 2160 maximum."); int stride = b.PixelWidth * 4; var px = new byte[stride * b.PixelHeight]; b.CopyPixels(px, stride, 0); _pixels = NeuralImage.FromBgra(px, b.PixelWidth, b.PixelHeight, stride); Before = b; After = null; Raise(nameof(Before)); Raise(nameof(After));
    }
    private static BitmapSource ToBitmap(NeuralImage i) { var b = BitmapSource.Create(i.Width, i.Height, 96, 96, PixelFormats.Bgra32, null, i.ToBgra(), i.Width * 4); b.Freeze(); return b; }
    public override void Enter() { var keep = Model?.File; Models = NeuralModels.List(Path.Combine(AppContext.BaseDirectory, "modeles"), Bridge.Paths.Models); Model = Models.FirstOrDefault(m => m.File == keep) ?? Models.FirstOrDefault(); Raise(nameof(Models)); Raise(nameof(Model)); }
}

public sealed class PerfViewModel : PageViewModel
{
    private const int Points = 90; private readonly List<double?> _history = []; private readonly DispatcherTimer _timer = new() { Interval = TimeSpan.FromSeconds(1) }; private PerfMonitor? _monitor; private bool _sampling;
    public PerfViewModel(MainViewModel m) : base(m, "Performances") => _timer.Tick += async (_, _) => await SampleAsync();
    public string Load { get; private set; } = "…"; public string Dedicated { get; private set; } = "…"; public string Shared { get; private set; } = "…"; public string Shaders { get; private set; } = "…"; public PointCollection Curve { get; private set; } = [];
    public IReadOnlyList<string> Screens { get; } = ["1280 x 720", "1280 x 800", "1920 x 1080", "1920 x 1200", "2560 x 1440", "3840 x 2160"]; public IReadOnlyList<int> Targets { get; } = [30, 40, 60, 90, 120]; public IReadOnlyList<int> Rates { get; } = [60, 75, 90, 120, 144, 165];
    private string _screen = "1920 x 1080"; public string Screen { get => _screen; set { Set(ref _screen, value); Raise(nameof(Advice)); } }
    private int _target = 60; public int Target { get => _target; set { Set(ref _target, value); Raise(nameof(Advice)); } }
    private int _rate = 60; public int Rate { get => _rate; set { Set(ref _rate, value); Raise(nameof(Advice)); } }
    public AdviceText? Advice { get { if (Bridge.Gpu is not { } g) return null; var s = _screen.Split(" x ").Select(int.Parse).ToArray(); return new(Advisor.Recommend(g, s[0], s[1], _target, _rate, Bridge.State.Proofs)); } }
    public void Update() => Raise(nameof(Advice));
    private async Task SampleAsync()
    {
        if (_sampling || Bridge.Gpu is not { } g) return; _sampling = true;
        try
        {
            var s = await Task.Run(() => (_monitor ??= new()).Sample(g.Luid)); static string Mb(double? v) => v is { } x ? $"{x / 1024:0.0} Go" : "Indisponible";
            Load = s.GpuPercent is { } p ? $"{p:0} %" : "Indisponible"; Dedicated = Mb(s.DedicatedMb); Shared = Mb(s.SharedMb); Shaders = $"{(s.ShaderCompiling ? "En cours" : "Au repos")} · cache {s.ShaderCacheMb:0} Mo";
            _history.Add(s.GpuPercent); if (_history.Count > Points) _history.RemoveAt(0); Curve = [.. _history.Select((v, i) => (v, i)).Where(x => x.v is not null).Select(x => new Point(x.i * 10, 100 - x.v!.Value))]; foreach (var n in new[] { nameof(Load), nameof(Dedicated), nameof(Shared), nameof(Shaders), nameof(Curve) }) Raise(n);
        }
        catch (Exception e) { Log.Error("Mesure impossible", e); _timer.Stop(); } finally { _sampling = false; }
    }
    public override void Enter() { Update(); _timer.Start(); _ = SampleAsync(); }
    public override void Leave() => _timer.Stop();
}
public sealed record AdviceText(Advice A)
{
    public string Headline => $"{Labels.Of(A.Upscaler)}, qualité « {A.Quality} »"; public string Resolution => $"Le jeu calcule en {A.RenderW} x {A.RenderH}, le moteur agrandit."; public string Limit => $"Limite conseillée : {A.FpsLimit} images par seconde"; public IReadOnlyList<string> Reasons => A.Reasons;
}

public sealed class BackupRow(BackupManifest m) { public BackupManifest Manifest { get; } = m; public string Name => Manifest.GameName; public string Detail => $"{Manifest.Created:dd/MM/yyyy HH:mm} · {Manifest.Engine} · {Manifest.Entries.Count} fichiers"; public bool CanRestore => Manifest.State != BackupState.Restaure; public string State => CanRestore ? "En place" : "Restauré"; }
public sealed class JournalViewModel : PageViewModel
{
    public ObservableCollection<string> Lines { get; } = []; public Command Restore { get; } public Command OpenLogs { get; } public Command OpenBackups { get; } public Command SaveSteam { get; } public string SteamPath { get; set; }
    public JournalViewModel(MainViewModel m) : base(m, "Journal et sauvegardes")
    {
        SteamPath = Bridge.State.SteamPath; Log.Written += l => Application.Current?.Dispatcher.BeginInvoke(() => { Lines.Add(l); if (Lines.Count > 400) Lines.RemoveAt(0); });
        Restore = Do(async p => { var b = ((BackupRow)p!).Manifest; var r = await Task.Run(() => Bridge.Files.Restore(b)); Raise(nameof(Backups)); foreach (var g in Main.Games.Items.Where(g => g.Game.Id == b.GameId)) { g.Active = false; g.Refresh(); } Main.Show(r.Conflicts.Count > 0 ? string.Join(" ", r.Conflicts) : $"{b.GameName} est revenu à son état d'origine.", r.Conflicts.Count > 0); }, "Restauration…");
        OpenLogs = Do(_ => Open(Bridge.Paths.Logs)); OpenBackups = Do(_ => Open(Bridge.Paths.Backups));
        SaveSteam = Do(async _ => { if (!Directory.Exists(Path.Combine(SteamPath, "steamapps"))) throw new BridgeException("Ce dossier ne contient pas Steam (« steamapps » introuvable)."); Bridge.State.SteamPath = SteamPath; Bridge.Save(); await Main.Games.Refresh.RunAsync(); Main.Show("Dossier Steam enregistré."); });
    }
    public IReadOnlyList<BackupRow> Backups => [.. Bridge.Files.All().Select(m => new BackupRow(m))];
    public override void Enter() => Raise(nameof(Backups));
}
