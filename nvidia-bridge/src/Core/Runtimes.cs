using System.Runtime.InteropServices;
using System.Security.Cryptography.X509Certificates;

namespace NvidiaBridge;

public sealed record SignatureInfo(bool Valid, string? Signer, string Detail);
public interface ISignatureVerifier { SignatureInfo Verify(string path); }

/// <summary>Vérification Authenticode par Windows (WinVerifyTrust) : le fichier n'a pas été modifié et son signataire est reconnu.</summary>
public sealed unsafe class WindowsSignatureVerifier : ISignatureVerifier
{
    [StructLayout(LayoutKind.Sequential)] private struct FileInfoW { public uint Size; public char* Path; public nint File; public nint Subject; }
    [StructLayout(LayoutKind.Sequential)] private struct TrustData { public uint Size; public nint Policy, Sip; public uint Ui, Revocation, Union; public FileInfoW* File; public uint StateAction; public nint State; public char* Url; public uint Flags, Context; public nint SignatureSettings; }
    [DllImport("wintrust.dll")] private static extern int WinVerifyTrust(nint hwnd, Guid* action, TrustData* data);

    public SignatureInfo Verify(string path)
    {
        if (!OperatingSystem.IsWindows()) return new(false, null, "Vérification possible seulement sous Windows.");
        int r; var action = new Guid("00AAC56B-CD44-11d0-8CC2-00C04FC295EE");
        fixed (char* p = path)
        {
            var f = new FileInfoW { Size = (uint)sizeof(FileInfoW), Path = p };
            var d = new TrustData { Size = (uint)sizeof(TrustData), Ui = 2, Revocation = 0, Union = 1, File = &f, StateAction = 1, Flags = 0x1000 /* pas d'accès réseau */ };
            r = WinVerifyTrust(-1, &action, &d); d.StateAction = 2; WinVerifyTrust(-1, &action, &d);
        }
        string? signer = null;
#pragma warning disable SYSLIB0057 // seule API qui lit le signataire d'un exécutable
        try { using var c = X509Certificate.CreateFromSignedFile(path); using var c2 = new X509Certificate2(c); signer = c2.GetNameInfo(X509NameType.SimpleName, false); } catch (System.Security.Cryptography.CryptographicException) { }
#pragma warning restore SYSLIB0057
        return (uint)r switch
        {
            0 => new(true, signer, "Signature valide"), 0x800B0100 => new(false, null, "Aucune signature"), 0x80096010 => new(false, signer, "Fichier modifié après signature"),
            0x800B0101 => new(false, signer, "Certificat expiré"), 0x800B010C => new(false, signer, "Certificat révoqué"), _ => new(false, signer, $"Signature refusée (0x{r:X8})")
        };
    }
}

public sealed record RuntimeInfo
{
    public string Name { get; init; } = "";
    public string Label { get; init; } = "";
    public Version? Version { get; init; }
    public string Sha256 { get; init; } = "";
    public bool SignatureValid { get; init; }
    public string? Signer { get; init; }
    public string SignatureDetail { get; init; } = "";
    public string Source { get; init; } = "";
    public DateTime Added { get; init; } = DateTime.Now;
    [System.Text.Json.Serialization.JsonIgnore] public string Path { get; init; } = "";
    [System.Text.Json.Serialization.JsonIgnore] public string Compatibility { get; init; } = "";
    [System.Text.Json.Serialization.JsonIgnore] public string ShortSha => Sha256.Length > 16 ? Sha256[..16] + "…" : Sha256;
}

/// <summary>
/// Bibliothèque des DLL NVIDIA de l'utilisateur. Elles viennent UNIQUEMENT de ses propres jeux ou fichiers : aucun téléchargement n'existe
/// dans cette classe. Un fichier non signé par NVIDIA est refusé.
/// </summary>
public sealed class RuntimeStore(AppPaths paths, ISignatureVerifier verifier)
{
    public static readonly IReadOnlyDictionary<string, string> Known = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase)
    { ["nvngx_dlss.dll"] = "Super Resolution", ["nvngx_dlssg.dll"] = "Frame Generation", ["nvngx_dlssd.dll"] = "Ray Reconstruction", ["nvngx_dlssnr.dll"] = "Neural Rendering" };
    public static readonly Version NrMinimum = new(310, 8, 0, 0), NrCc = new(310, 9, 16, 0);

    public RuntimeInfo Inspect(string path, string source)
    {
        var name = Path.GetFileName(path); if (!Known.TryGetValue(name, out var label)) throw new BridgeException($"{name} n'est pas une DLL DLSS connue ({string.Join(", ", Known.Keys)}).");
        var pe = PeFile.TryRead(path) ?? throw new BridgeException($"{name} n'est pas une DLL Windows valide.");
        var s = verifier.Verify(path);
        return new() { Name = name.ToLowerInvariant(), Label = label, Version = pe.FileVersion, Sha256 = Hash.Sha256(path), SignatureValid = s.Valid && pe is { Is64: true, IsDll: true }, Signer = s.Signer, SignatureDetail = pe.Is64 ? s.Detail : "DLL 32 bits", Source = source, Path = path, Compatibility = Compat(name, pe.FileVersion) };
    }

    public static string Compat(string name, Version? v) => name.ToLowerInvariant() switch
    {
        "nvngx_dlssnr.dll" when v is null => "Version illisible.",
        "nvngx_dlssnr.dll" when v < NrMinimum => $"Trop ancienne : {NrMinimum} minimum pour les outils Neural Rendering tiers.",
        "nvngx_dlssnr.dll" => $"Version acceptée par NeuralHub{(v >= NrCc ? ", modèle « CC » compris" : $" (modèle « CC » : {NrCc} minimum)")}. Ne s'exécute pas seule sur AMD.",
        "nvngx_dlss.dll" => "Ne s'exécute pas sur AMD, et n'est pas nécessaire : la traduction répond à sa place.",
        _ => "Ne s'exécute pas sur AMD ou Intel. Utile seulement à un outil tiers comme NeuralHub."
    };

    public RuntimeInfo Import(string path, string source)
    {
        var i = Inspect(path, source);
        if (!i.SignatureValid || i.Signer?.Contains("NVIDIA", StringComparison.OrdinalIgnoreCase) != true) throw new BridgeException($"{i.Name} refusé : {(i.SignatureValid ? $"signé par « {i.Signer} » et non par NVIDIA" : i.SignatureDetail)}.");
        var dir = Path.Combine(paths.Runtimes, Path.GetFileNameWithoutExtension(i.Name), $"{i.Version}-{i.Sha256[..8]}"); Directory.CreateDirectory(dir);
        var target = Path.Combine(dir, i.Name); File.Copy(path, target, true);
        if (Hash.Sha256(target) != i.Sha256) { File.Delete(target); throw new BridgeException("La copie est abîmée. Réessaie."); }
        Json.Save(Path.Combine(dir, "info.json"), i); Log.Info($"Runtime importé : {i.Name} {i.Version} {i.Sha256}"); return i with { Path = target };
    }

    /// <summary>Relit la bibliothèque et recalcule chaque empreinte : une DLL modifiée depuis l'import est signalée.</summary>
    public List<RuntimeInfo> List()
    {
        var l = new List<RuntimeInfo>();
        foreach (var f in Directory.EnumerateFiles(paths.Runtimes, "info.json", SearchOption.AllDirectories))
        {
            if (Json.Load<RuntimeInfo>(f) is not { } i || !Known.ContainsKey(i.Name)) continue; var p = Path.Combine(Path.GetDirectoryName(f)!, i.Name); if (!File.Exists(p)) continue;
            bool same = Hash.Sha256(p) == i.Sha256; l.Add(i with { Path = p, SignatureValid = same && i.SignatureValid, SignatureDetail = same ? i.SignatureDetail : "Modifiée depuis l'import !", Compatibility = Compat(i.Name, i.Version) });
        }
        return [.. l.OrderBy(i => i.Name).ThenByDescending(i => i.Version)];
    }
    public void Remove(RuntimeInfo i)
    {
        var d = Path.GetDirectoryName(Path.GetFullPath(i.Path))!; if (!d.StartsWith(Path.GetFullPath(paths.Runtimes) + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase)) throw new BridgeException("Ce fichier n'est pas dans la bibliothèque.");
        Directory.Delete(d, true);
    }
}
