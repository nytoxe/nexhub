using System.Security.Cryptography;
using System.Text.Encodings.Web;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace NvidiaBridge;

/// <summary>Erreur attendue dont le message est destiné à l'utilisateur.</summary>
public sealed class BridgeException(string message, Exception? inner = null) : Exception(message, inner);

/// <summary>Dossiers de l'application. Tout est dans le profil de l'utilisateur ; rien n'est écrit dans Windows.</summary>
public sealed class AppPaths(string root)
{
    public static AppPaths Default => new(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "NvidiaBridge"));
    public string Root { get; } = Directory.CreateDirectory(root).FullName;
    public string Backups => Sub("sauvegardes");
    public string Engines => Sub("moteurs");
    public string Runtimes => Sub("runtimes");
    public string Reports => Sub("rapports");
    public string Models => Sub("modeles");
    public string Sandbox => Sub("essais");
    public string Logs => Sub("journaux");
    public string StateFile => Path.Combine(Root, "etat.json");
    private string Sub(string name) => Directory.CreateDirectory(Path.Combine(Root, name)).FullName;
}

public static class Json
{
    public static readonly JsonSerializerOptions Options = new()
    {
        WriteIndented = true, PropertyNameCaseInsensitive = true, Encoder = JavaScriptEncoder.UnsafeRelaxedJsonEscaping,
        Converters = { new JsonStringEnumConverter() }, DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull
    };
    /// <summary>Écriture atomique : le fichier est soit l'ancien, soit le nouveau, jamais un mélange.</summary>
    public static void Save<T>(string path, T value)
    {
        var tmp = path + ".tmp";
        using (var s = new FileStream(tmp, FileMode.Create, FileAccess.Write)) { JsonSerializer.Serialize(s, value, Options); s.Flush(true); }
        File.Move(tmp, path, true);
    }
    public static T? Load<T>(string path) where T : class
    {
        if (!File.Exists(path)) return null;
        try { return JsonSerializer.Deserialize<T>(File.ReadAllText(path), Options); }
        catch (JsonException e) { Log.Error($"Fichier illisible, mis de côté : {path}", e); File.Move(path, path + ".illisible", true); return null; }
    }
}

public static class Hash
{
    public static string Sha256(string path) { using var s = File.OpenRead(path); return Convert.ToHexStringLower(SHA256.HashData(s)); }
}

/// <summary>Journal texte, un fichier par jour, 14 jours conservés.</summary>
public static class Log
{
    private static readonly Lock Gate = new();
    private static string? _dir;
    public static event Action<string>? Written;
    public static string? CurrentFile => _dir is null ? null : Path.Combine(_dir, $"bridge-{DateTime.Now:yyyy-MM-dd}.log");
    public static void Start(string dir)
    {
        _dir = dir;
        foreach (var f in Directory.GetFiles(dir, "bridge-*.log")) if (File.GetLastWriteTime(f) < DateTime.Now.AddDays(-14)) try { File.Delete(f); } catch (IOException) { }
    }
    public static void Info(string m) => Write("INFO", m);
    public static void Warn(string m) => Write("ATTENTION", m);
    public static void Error(string m, Exception? e = null) => Write("ERREUR", e is null ? m : $"{m}{Environment.NewLine}{e}");
    private static void Write(string level, string m)
    {
        var line = $"{DateTime.Now:HH:mm:ss.fff} [{level}] {m}";
        lock (Gate) if (CurrentFile is { } f) try { File.AppendAllText(f, line + Environment.NewLine); } catch (IOException) { }
        Written?.Invoke(line);
    }
}
