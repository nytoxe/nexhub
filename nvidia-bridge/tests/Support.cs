using System.Buffers.Binary;
using System.Text;

namespace NvidiaBridge.Tests;

public sealed class WindowsFact : FactAttribute { public WindowsFact() { if (!OperatingSystem.IsWindows()) Skip = "Windows seulement"; } }
/// <summary>Essais complets avec le vrai moteur téléchargé (NVBRIDGE_E2E=1).</summary>
public sealed class E2EFact : FactAttribute { public E2EFact() { if (!OperatingSystem.IsWindows() || Environment.GetEnvironmentVariable("NVBRIDGE_E2E") != "1") Skip = "Essai complet : Windows et NVBRIDGE_E2E=1"; } }

public sealed class TempDir : IDisposable
{
    public string Path { get; } = Directory.CreateTempSubdirectory("nvbridge-").FullName;
    public string this[string rel] => System.IO.Path.Combine(Path, rel.Replace('/', System.IO.Path.DirectorySeparatorChar));
    public string Write(string rel, string text) => Write(rel, Encoding.UTF8.GetBytes(text));
    public string Write(string rel, byte[] data) { var p = this[rel]; Directory.CreateDirectory(System.IO.Path.GetDirectoryName(p)!); File.WriteAllBytes(p, data); return p; }
    /// <summary>Photographie exacte du dossier : chemins et empreintes.</summary>
    public Dictionary<string, string> Snapshot(string sub = "") => Directory.EnumerateFileSystemEntries(this[sub], "*", SearchOption.AllDirectories).ToDictionary(p => System.IO.Path.GetRelativePath(Path, p), p => Directory.Exists(p) ? "dossier" : Hash.Sha256(p));
    public void Dispose() { try { Directory.Delete(Path, true); } catch (IOException) { } catch (UnauthorizedAccessException) { } }
}

public sealed class FakeVerifier(bool valid, string? signer) : ISignatureVerifier { public SignatureInfo Verify(string path) => new(valid, signer, valid ? "Signature valide" : "Aucune signature"); }

/// <summary>Fabrique de petits fichiers PE valides (non exécutables) : imports, imports différés, version.</summary>
public static class FakePe
{
    public static byte[] Make(string[]? imports = null, Version? version = null, bool x64 = true, bool dll = false, string? original = null, string? text = null)
    {
        const int Rva = 0x1000, Raw = 0x200; var sec = new byte[0x1000]; imports ??= [];
        int names = 20 * (imports.Length + 1);
        for (int i = 0; i < imports.Length; i++) { W32(sec, i * 20 + 12, (uint)(Rva + names)); var b = Encoding.ASCII.GetBytes(imports[i]); b.CopyTo(sec, names); names += b.Length + 1; }
        int res = 0x800; if (version is not null)
        {
            W32(sec, res, 0xFEEF04BD); W32(sec, res + 4, 0x00010000); W32(sec, res + 8, (uint)(version.Major << 16 | version.Minor)); W32(sec, res + 12, (uint)(version.Build << 16 | version.Revision));
            if (original is not null) Encoding.Unicode.GetBytes("OriginalFilename\0\0" + original + "\0").CopyTo(sec, res + 64);
        }
        if (text is not null) Encoding.ASCII.GetBytes(text).CopyTo(sec, 0xC00);
        var f = new byte[Raw + sec.Length]; f[0] = (byte)'M'; f[1] = (byte)'Z'; W32(f, 0x3C, 0x80); W32(f, 0x80, 0x4550); int c = 0x84, optSize = x64 ? 240 : 224;
        W16(f, c, x64 ? 0x8664 : 0x14C); W16(f, c + 2, 1); W16(f, c + 16, optSize); W16(f, c + 18, dll ? 0x2022 : 0x22); int o = c + 20; W16(f, o, x64 ? 0x20B : 0x10B);
        W32(f, o + 32, 0x1000); W32(f, o + 36, 0x200); W32(f, o + 56, 0x2000); W32(f, o + 60, Raw); W16(f, o + 68, 3); W32(f, o + (x64 ? 108 : 92), 16); int d = o + (x64 ? 112 : 96);
        if (imports.Length > 0) { W32(f, d + 8, Rva); W32(f, d + 12, (uint)(20 * (imports.Length + 1))); }
        if (version is not null) { W32(f, d + 16, (uint)(Rva + res)); W32(f, d + 20, 0x400); }
        int s = o + optSize; Encoding.ASCII.GetBytes(".rdata").CopyTo(f, s); W32(f, s + 8, 0x1000); W32(f, s + 12, Rva); W32(f, s + 16, 0x1000); W32(f, s + 20, Raw); W32(f, s + 36, 0x40000040); sec.CopyTo(f, Raw); return f;
    }
    private static void W32(byte[] b, int at, uint v) => BinaryPrimitives.WriteUInt32LittleEndian(b.AsSpan(at), v);
    private static void W16(byte[] b, int at, int v) => BinaryPrimitives.WriteUInt16LittleEndian(b.AsSpan(at), (ushort)v);
}

public static class Samples
{
    public static GpuInfo R780M => new() { Name = "AMD Radeon 780M Graphics", VendorId = 0x1002, DeviceId = 0x15BF, Driver = "32.0.1", D3d11 = true, D3d12 = true, Uma = true, ShaderModel = "6.7" };
    public static TranslationProof Proof(Upscaler u, double ms, bool ok = true) => new() { Gpu = R780M.Name, Driver = R780M.Driver, Upscaler = u, Success = ok, GpuMs = ms, Output = "1920x1080", Render = "960x540", Error = ok ? null : "raté" };
}
