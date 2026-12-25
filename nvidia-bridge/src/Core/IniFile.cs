namespace NvidiaBridge;

/// <summary>Modifie des clés existantes d'un fichier .ini en conservant commentaires, ordre et fins de ligne.</summary>
public sealed class IniFile(string text)
{
    private readonly List<string> _lines = [.. text.Split('\n')];
    public static IniFile Load(string path) => new(File.ReadAllText(path));
    public override string ToString() => string.Join('\n', _lines);
    public string? Get(string section, string key) => Find(section, key) is >= 0 and var i ? _lines[i][(_lines[i].IndexOf('=') + 1)..].Trim() : null;

    /// <returns>false si la clé n'existe pas : une clé inconnue du moteur n'est jamais ajoutée.</returns>
    public bool Set(string section, string key, string value)
    {
        int i = Find(section, key); if (i < 0) return false;
        _lines[i] = $"{key}={value}{(_lines[i].EndsWith('\r') ? "\r" : "")}"; return true;
    }
    private int Find(string section, string key)
    {
        string cur = "";
        for (int i = 0; i < _lines.Count; i++)
        {
            var l = _lines[i].Trim(); if (l.Length == 0 || l[0] is ';' or '#') continue;
            if (l[0] == '[' && l.IndexOf(']') is > 0 and var e) { cur = l[1..e]; continue; }
            int q = l.IndexOf('='); if (q > 0 && cur.Equals(section, StringComparison.OrdinalIgnoreCase) && l[..q].Trim().Equals(key, StringComparison.OrdinalIgnoreCase)) return i;
        }
        return -1;
    }
}
