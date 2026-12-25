using System.Buffers.Binary;
using System.Reflection.PortableExecutable;
using System.Text;

namespace NvidiaBridge;

/// <summary>Lecture seule d'un exe ou d'une DLL Windows : architecture, imports, version. N'exécute jamais le fichier.</summary>
public sealed class PeFile
{
    public bool Is64 { get; private init; }
    public bool IsDll { get; private init; }
    public IReadOnlyList<string> Imports { get; private init; } = [];
    public Version? FileVersion { get; private init; }
    public string? OriginalName { get; private init; }

    /// <returns>null si ce n'est pas un exécutable Windows valide.</returns>
    public static PeFile? TryRead(string path)
    {
        try
        {
            using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            using var pe = new PEReader(fs);
            var h = pe.PEHeaders;
            if (h.PEHeader is not { } opt) return null;
            bool x64 = opt.Magic == PEMagic.PE32Plus;
            var imports = new List<string>();
            ReadNames(pe, opt.ImportTableDirectory.RelativeVirtualAddress, 20, 12, imports);
            ReadNames(pe, opt.DelayImportTableDirectory.RelativeVirtualAddress, 32, 4, imports);
            var (version, original) = ReadVersion(pe, opt.ResourceTableDirectory);
            return new PeFile { Is64 = x64 && h.CoffHeader.Machine == Machine.Amd64, IsDll = h.IsDll, Imports = imports.Distinct(StringComparer.OrdinalIgnoreCase).ToList(), FileVersion = version, OriginalName = original };
        }
        catch (Exception e) when (e is BadImageFormatException or IOException or UnauthorizedAccessException or ArgumentException or InvalidOperationException or OverflowException) { return null; }
    }

    private static void ReadNames(PEReader pe, int rva, int size, int nameOffset, List<string> into)
    {
        for (int i = 0; rva > 0 && i < 1024; i++)
        {
            var block = pe.GetSectionData(rva + i * size); if (block.Length < size) return;
            int name = block.GetReader(nameOffset, 4).ReadInt32(); if (name <= 0) return;
            var text = pe.GetSectionData(name); if (text.Length == 0) return;
            var r = text.GetReader(0, Math.Min(text.Length, 260)); var sb = new StringBuilder();
            while (r.RemainingBytes > 0 && r.ReadByte() is var b && b != 0) sb.Append((char)b);
            if (sb.Length > 0) into.Add(sb.ToString());
        }
    }

    private static (Version?, string?) ReadVersion(PEReader pe, DirectoryEntry dir)
    {
        if (dir.Size == 0) return default;
        var block = pe.GetSectionData(dir.RelativeVirtualAddress);
        ReadOnlySpan<byte> d = block.GetReader(0, Math.Min(block.Length, dir.Size)).ReadBytes(Math.Min(block.Length, dir.Size));
        // VS_FIXEDFILEINFO : signature 0xFEEF04BD, puis structure 1.0, puis la version sur 2 x 32 bits.
        int at = d.IndexOf(new byte[] { 0xBD, 0x04, 0xEF, 0xFE, 0x00, 0x00, 0x01, 0x00 });
        if (at < 0 || at + 16 > d.Length) return default;
        uint ms = BinaryPrimitives.ReadUInt32LittleEndian(d[(at + 8)..]), ls = BinaryPrimitives.ReadUInt32LittleEndian(d[(at + 12)..]);
        string? original = null; var key = Encoding.Unicode.GetBytes("OriginalFilename\0"); int k = d[at..].IndexOf(key);
        if (k >= 0)
        {
            var rest = d[(at + k + key.Length)..]; int i = 0; while (i + 1 < rest.Length && rest[i] == 0 && rest[i + 1] == 0) i += 2;
            var sb = new StringBuilder(); for (; i + 1 < rest.Length && sb.Length < 260; i += 2) { char c = (char)(rest[i] | rest[i + 1] << 8); if (c == 0) break; sb.Append(c); }
            original = sb.ToString();
        }
        return (new Version((int)(ms >> 16), (int)(ms & 0xFFFF), (int)(ls >> 16), (int)(ls & 0xFFFF)), original);
    }

    /// <summary>Cherche des textes (ASCII ou UTF-16) dans un fichier, par blocs. Sert à repérer une DLL chargée à la demande.</summary>
    public static HashSet<string> FindStrings(string path, params string[] needles)
    {
        var found = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var pats = needles.SelectMany(n => new[] { (n, Encoding.ASCII.GetBytes(n)), (n, Encoding.Unicode.GetBytes(n)) }).ToArray();
        int overlap = pats.Max(p => p.Item2.Length); var buf = new byte[4 << 20];
        try
        {
            using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete, 1);
            int keep = 0, n;
            while (found.Count < needles.Length && (n = fs.Read(buf, keep, buf.Length - keep)) > 0)
            {
                var span = buf.AsSpan(0, keep + n);
                foreach (var (name, p) in pats) if (!found.Contains(name) && span.IndexOf(p) >= 0) found.Add(name);
                keep = Math.Min(overlap, span.Length); span[^keep..].CopyTo(buf);
            }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { Log.Warn($"Lecture impossible : {path} ({e.Message})"); }
        return found;
    }
}
