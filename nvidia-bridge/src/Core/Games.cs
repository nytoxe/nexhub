using System.Text.Json;
using System.Text.RegularExpressions;

namespace NvidiaBridge;

public enum Store { Steam, Epic, Manuel }
public sealed record Game(string Id, string Name, Store Store, string InstallPath);

public enum GameEngine { Inconnu, Unreal, Unity }
public enum ApiEvidence { Absente, Texte, Import }
public sealed record TechFile(string Name, string Path, Version? Version, string Label);

/// <summary>Ce qui a été vu dans les fichiers du jeu. « Présent » ne veut pas dire « fonctionne ».</summary>
public sealed record GameAnalysis
{
    public Game Game { get; init; } = null!;
    public string? ExePath { get; init; }
    public string? ExeDir => ExePath is null ? null : Path.GetDirectoryName(ExePath);
    public bool Is64 { get; init; }
    public GameEngine Engine { get; init; }
    public ApiEvidence Dx11 { get; init; }
    public ApiEvidence Dx12 { get; init; }
    public ApiEvidence Vulkan { get; init; }
    public IReadOnlyList<TechFile> Files { get; init; } = [];
    public IReadOnlyList<string> AntiCheats { get; init; } = [];
    public IReadOnlyList<string> Notes { get; init; } = [];

    public TechFile? Find(string name) => Files.Where(f => f.Name.Equals(name, StringComparison.OrdinalIgnoreCase)).MaxBy(f => f.Version);
    public bool HasDlss => Find("nvngx_dlss.dll") is not null;
    public bool HasDlssG => Find("nvngx_dlssg.dll") is not null || Find("sl.dlss_g.dll") is not null;
    public bool HasDlssD => Find("nvngx_dlssd.dll") is not null || Find("sl.dlss_d.dll") is not null;
    public bool HasDlssNr => Find("nvngx_dlssnr.dll") is not null;
    public bool HasFsr => Files.Any(f => f.Label.StartsWith("FSR", StringComparison.Ordinal));
    public bool HasXess => Files.Any(f => f.Label.StartsWith("XeSS", StringComparison.Ordinal));
    public Version? Streamline => (Find("sl.interposer.dll") ?? Find("sl.common.dll"))?.Version;
    public bool SupportsDx(int v) => (v == 12 ? Dx12 : Dx11) != ApiEvidence.Absente;
}

/// <summary>Détection des jeux : lecture seule des fichiers des lanceurs.</summary>
public static class GameScanner
{
    public static List<Game> ScanSteam(string steamPath)
    {
        var libs = new HashSet<string>(StringComparer.OrdinalIgnoreCase) { Path.Combine(steamPath, "steamapps") }; var games = new List<Game>();
        try { foreach (Match m in Regex.Matches(File.ReadAllText(Path.Combine(steamPath, "steamapps", "libraryfolders.vdf")), "\"path\"\\s+\"([^\"]+)\"")) libs.Add(Path.Combine(m.Groups[1].Value.Replace(@"\\", @"\"), "steamapps")); }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
        foreach (var lib in libs.Where(Directory.Exists))
            foreach (var f in Directory.GetFiles(lib, "appmanifest_*.acf"))
                try
                {
                    var t = File.ReadAllText(f); string? V(string k) => Regex.Match(t, $"\"{k}\"\\s+\"([^\"]+)\"") is { Success: true } m ? m.Groups[1].Value : null;
                    if (V("appid") is not { } id || V("name") is not { } name || V("installdir") is not { } dir || id == "228980" || Regex.IsMatch(name, "Steamworks|Proton|Steam Linux", RegexOptions.IgnoreCase)) continue;
                    var path = Path.Combine(lib, "common", dir); if (Directory.Exists(path)) games.Add(new($"steam:{id}", name, Store.Steam, path));
                }
                catch (Exception e) when (e is IOException or UnauthorizedAccessException) { Log.Warn($"Fiche Steam illisible : {f}"); }
        return games;
    }

    public static List<Game> ScanEpic(string manifests)
    {
        var games = new List<Game>(); if (!Directory.Exists(manifests)) return games;
        foreach (var f in Directory.GetFiles(manifests, "*.item"))
            try
            {
                using var d = JsonDocument.Parse(File.ReadAllText(f)); var r = d.RootElement; string? V(string k) => r.TryGetProperty(k, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() : null;
                if (V("DisplayName") is not { } name || V("AppName") is not { } app || V("InstallLocation") is not { } loc || !Directory.Exists(loc) || r.TryGetProperty("bIsIncompleteInstall", out var inc) && inc.ValueKind == JsonValueKind.True) continue;
                games.Add(new($"epic:{app}", name, Store.Epic, loc));
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException or JsonException) { Log.Warn($"Fiche Epic illisible : {f}"); }
        return games.DistinctBy(g => g.InstallPath, StringComparer.OrdinalIgnoreCase).ToList(); // les extensions partagent le dossier du jeu
    }

    public static Game Manual(string folder) => Directory.Exists(folder)
        ? new($"manuel:{Convert.ToHexStringLower(System.Security.Cryptography.SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(Path.GetFullPath(folder).ToLowerInvariant())))[..16]}", Path.GetFileName(Path.TrimEndingDirectorySeparator(folder)), Store.Manuel, Path.GetFullPath(folder))
        : throw new BridgeException("Ce dossier n'existe pas.");
}

public static class GameAnalyzer
{
    private static readonly (string Pattern, string Label)[] Tech =
    [
        (@"^nvngx_dlss\.dll$", "DLSS Super Resolution"), (@"^nvngx_dlssg\.dll$", "DLSS Frame Generation"), (@"^nvngx_dlssd\.dll$", "DLSS Ray Reconstruction"), (@"^nvngx_dlssnr\.dll$", "DLSS Neural Rendering"),
        (@"^sl\..+\.dll$", "NVIDIA Streamline"), (@"^amd_fidelityfx_.*\.dll$", "FSR (AMD FidelityFX)"), (@"^ffx_.*\.dll$", "FSR (AMD FidelityFX)"), (@"^libxess.*\.dll$", "XeSS (Intel)"), (@"^d3d12core\.dll$", "Direct3D 12 Agility SDK")
    ];
    private static readonly (string Pattern, string Label)[] AntiCheat =
    [
        (@"^(EasyAntiCheat.*|start_protected_game\.exe)$", "Easy Anti-Cheat"), (@"^(BattlEye|BEService.*\.exe|BEClient.*\.dll)$", "BattlEye"), (@"^EAAntiCheat.*", "EA AntiCheat"), (@"^(vgk\.sys|vgc\.exe)$", "Riot Vanguard"),
        (@"^(GameGuard|GameMon.*\.des)$", "nProtect GameGuard"), (@"^(mhyprot.*\.sys|HoYoKProtect\.sys)$", "HoYoverse"), (@"^(xigncode.*|x3\.xem)$", "XIGNCODE3"), (@"^(PunkBuster|pbsvc.*\.exe)$", "PunkBuster"),
        (@"^randgrid\.sys$", "Ricochet"), (@"^(AntiCheatExpert|ACE-.*\.(sys|exe))$", "AntiCheatExpert"), (@"^.*equ8.*\.(exe|sys|dll)$", "EQU8"), (@"^denuvo-anti-cheat.*", "Denuvo Anti-Cheat")
    ];
    // Jeux protégés par VAC : rien n'est visible dans leurs fichiers.
    private static readonly HashSet<string> Vac = ["steam:730", "steam:440", "steam:570", "steam:240", "steam:550", "steam:4000", "steam:10", "steam:221100", "steam:252490"];
    private const string NotAGame = @"crash|report|redist|setup|install|unins|launcher|updater|vc_|dxweb|dotnet|prereq|easyanticheat|start_protected|battleye|beservice|cefprocess|webhelper|overlay|benchmark|editor|server|nvbridge";
    private static readonly EnumerationOptions Walk = new() { RecurseSubdirectories = true, IgnoreInaccessible = true, MaxRecursionDepth = 9, AttributesToSkip = FileAttributes.ReparsePoint };

    public static GameAnalysis Analyze(Game game, string? exeOverride = null, CancellationToken ct = default)
    {
        var root = game.InstallPath; var notes = new List<string>(); var tech = new List<TechFile>(); var cheats = new SortedSet<string>(); var exes = new List<string>();
        if (!Directory.Exists(root)) return new() { Game = game, Notes = ["Dossier du jeu introuvable."] };
        foreach (var p in Directory.EnumerateFileSystemEntries(root, "*", Walk))
        {
            ct.ThrowIfCancellationRequested(); var name = Path.GetFileName(p);
            foreach (var (pat, label) in AntiCheat) if (Regex.IsMatch(name, pat, RegexOptions.IgnoreCase)) cheats.Add(label);
            if (name.EndsWith(".dll", StringComparison.OrdinalIgnoreCase)) { foreach (var (pat, label) in Tech) if (Regex.IsMatch(name, pat, RegexOptions.IgnoreCase)) { tech.Add(new(name, p, PeFile.TryRead(p)?.FileVersion, label)); break; } }
            else if (name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase)) exes.Add(p);
        }
        if (Vac.Contains(game.Id)) cheats.Add("VAC (Steam)");

        var exe = exeOverride is not null && File.Exists(exeOverride) ? exeOverride : PickExe(exes, game.Name);
        if (exe is null) return new() { Game = game, Files = tech, AntiCheats = [.. cheats], Notes = ["Aucun programme de jeu trouvé. Choisis l'exécutable à la main."] };
        var dir = Path.GetDirectoryName(exe)!; var pe = PeFile.TryRead(exe);
        var engine = Path.GetFileName(exe).Contains("-Shipping", StringComparison.OrdinalIgnoreCase) || Directory.Exists(Path.Combine(root, "Engine", "Binaries")) ? GameEngine.Unreal : File.Exists(Path.Combine(dir, "UnityPlayer.dll")) ? GameEngine.Unity : GameEngine.Inconnu;

        // API graphique : imports de l'exe et de ses propres DLL (preuve forte), sinon simple texte dans le binaire (indice).
        var imports = new HashSet<string>(pe?.Imports ?? [], StringComparer.OrdinalIgnoreCase); var scan = new List<string> { exe };
        foreach (var i in imports.ToList()) { var local = Path.Combine(dir, i); if (File.Exists(local) && !tech.Any(t => t.Path.Equals(local, StringComparison.OrdinalIgnoreCase))) { imports.UnionWith(PeFile.TryRead(local)?.Imports ?? []); scan.Add(local); } }
        var texts = new HashSet<string>(StringComparer.OrdinalIgnoreCase); string[] apis = ["d3d12.dll", "d3d11.dll", "vulkan-1.dll"];
        if (!apis.All(imports.Contains)) foreach (var f in scan.Take(6)) { ct.ThrowIfCancellationRequested(); texts.UnionWith(PeFile.FindStrings(f, apis)); }
        ApiEvidence E(string dll) => imports.Contains(dll) ? ApiEvidence.Import : texts.Contains(dll) ? ApiEvidence.Texte : ApiEvidence.Absente;
        var dx12 = E("d3d12.dll"); if (dx12 == ApiEvidence.Absente && tech.Any(t => t.Name.Equals("d3d12core.dll", StringComparison.OrdinalIgnoreCase))) dx12 = ApiEvidence.Texte;

        if (pe is null) notes.Add("Exécutable illisible (protégé ou réservé au Microsoft Store).");
        else if (!pe.Is64) notes.Add("Jeu 32 bits : les moteurs de traduction n'existent qu'en 64 bits.");
        if (cheats.Count > 0) notes.Add($"Anti-triche détecté ({string.Join(", ", cheats)}) : installation bloquée pour éviter un bannissement.");
        return new() { Game = game, ExePath = exe, Is64 = pe?.Is64 ?? false, Engine = engine, Dx11 = E("d3d11.dll"), Dx12 = dx12, Vulkan = E("vulkan-1.dll"), Files = tech, AntiCheats = [.. cheats], Notes = notes };
    }

    internal static string? PickExe(IEnumerable<string> exes, string gameName)
    {
        static string Norm(string s) => Regex.Replace(s.ToLowerInvariant(), "[^a-z0-9]", ""); var wanted = Norm(gameName);
        return exes.Where(e => !Regex.IsMatch(Path.GetFileNameWithoutExtension(e), NotAGame, RegexOptions.IgnoreCase) && !Regex.IsMatch(e, @"[\\/](_?CommonRedist|Redist|Engine[\\/]Extras|DotNet|Support)[\\/]", RegexOptions.IgnoreCase))
            .Select(e =>
            {
                var stem = Norm(Path.GetFileNameWithoutExtension(e)); double s = 0; var len = new FileInfo(e).Length; var pe = PeFile.TryRead(e);
                if (e.Contains("-Shipping", StringComparison.OrdinalIgnoreCase)) s += 100; if (pe?.Is64 == true) s += 30;
                if (pe?.Imports.Any(i => Regex.IsMatch(i, @"^(d3d1[12]|dxgi|vulkan-1|UnityPlayer)\.dll$", RegexOptions.IgnoreCase)) == true) s += 40;
                if (stem.Length > 2 && (wanted.Contains(stem) || stem.Contains(wanted))) s += 25;
                return (e, s: s + Math.Min(20, len / 5e6), len);
            }).OrderByDescending(x => x.s).ThenByDescending(x => x.len).Select(x => x.e).FirstOrDefault();
    }
}
