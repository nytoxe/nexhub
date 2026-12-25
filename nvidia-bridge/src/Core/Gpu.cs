using System.Text.RegularExpressions;

namespace NvidiaBridge;

public enum GpuVendor { Autre, Amd, Nvidia, Intel, Logiciel }
/// <summary>Famille de la puce : détermine les modèles FSR 4 possibles.</summary>
public enum GpuArch { Inconnue, RdnaAncienne, Rdna2, Rdna2Apu, Rdna3, Rdna3Apu, Rdna35Apu, Rdna4, GeForceSansRtx, Rtx2030, Rtx40Plus, IntelArc }

/// <summary>Capacités lues sur la vraie carte par la sonde (jamais déduites du nom).</summary>
public sealed record GpuInfo
{
    public int Index { get; init; }
    public string Name { get; init; } = "";
    public uint VendorId { get; init; }
    public uint DeviceId { get; init; }
    public uint Revision { get; init; }
    public string Luid { get; init; } = "";
    public ulong DedicatedBytes { get; init; }
    public ulong SharedBytes { get; init; }
    public bool Software { get; init; }
    public string Driver { get; init; } = "";
    public bool D3d11 { get; init; }
    public bool D3d12 { get; init; }
    public string? FeatureLevel { get; init; }
    public string? ShaderModel { get; init; }
    public bool WaveOps { get; init; }
    public int WaveMin { get; init; }
    public int WaveMax { get; init; }
    public bool Native16bit { get; init; }
    public string? RaytracingTier { get; init; }
    public bool Uma { get; init; }

    public GpuVendor Vendor => Software ? GpuVendor.Logiciel : VendorId switch { 0x1002 => GpuVendor.Amd, 0x10DE => GpuVendor.Nvidia, 0x8086 => GpuVendor.Intel, _ => GpuVendor.Autre };
    public GpuArch Arch => GpuCatalog.Classify(this);
    public bool IsApu => Arch is GpuArch.Rdna2Apu or GpuArch.Rdna3Apu or GpuArch.Rdna35Apu;
    public string ArchLabel => GpuCatalog.Label(Arch);
}

public static class GpuCatalog
{
    // Puces intégrées dont le nom Windows est parfois seulement « AMD Radeon(TM) Graphics ».
    private static readonly Dictionary<uint, GpuArch> AmdIds = new()
    {
        [0x15BF] = GpuArch.Rdna3Apu, [0x15C8] = GpuArch.Rdna3Apu, [0x1900] = GpuArch.Rdna3Apu, [0x1901] = GpuArch.Rdna3Apu, // Phoenix, Hawk Point : 740M / 760M / 780M
        [0x150E] = GpuArch.Rdna35Apu, // Strix Point : 880M / 890M
        [0x1681] = GpuArch.Rdna2Apu, [0x163F] = GpuArch.Rdna2Apu, [0x1435] = GpuArch.Rdna2Apu // Rembrandt : 660M / 680M ; Van Gogh : Steam Deck
    };

    public static GpuArch Classify(GpuInfo g)
    {
        string n = g.Name;
        switch (g.Vendor)
        {
            case GpuVendor.Amd:
                if (AmdIds.TryGetValue(g.DeviceId, out var a)) return a;
                if (Regex.IsMatch(n, @"\b(740M|760M|780M)\b")) return GpuArch.Rdna3Apu;
                if (Regex.IsMatch(n, @"\b(840M|860M|880M|890M|80[456]0S)\b")) return GpuArch.Rdna35Apu;
                if (Regex.IsMatch(n, @"\b(660M|680M)\b")) return GpuArch.Rdna2Apu;
                if (Regex.IsMatch(n, @"RX\s*90\d\d")) return GpuArch.Rdna4;
                if (Regex.IsMatch(n, @"RX\s*7\d\d\d")) return GpuArch.Rdna3;
                if (Regex.IsMatch(n, @"RX\s*6\d\d\d")) return GpuArch.Rdna2;
                if (Regex.IsMatch(n, @"RX\s*5\d\d\d")) return GpuArch.RdnaAncienne;
                return GpuArch.Inconnue;
            case GpuVendor.Nvidia:
                if (Regex.IsMatch(n, @"RTX\s*[45]0\d\d")) return GpuArch.Rtx40Plus;
                if (Regex.IsMatch(n, @"RTX\s*[23]0\d\d")) return GpuArch.Rtx2030;
                return Regex.IsMatch(n, "GTX|GT ") ? GpuArch.GeForceSansRtx : GpuArch.Inconnue;
            case GpuVendor.Intel: return n.Contains("Arc", StringComparison.OrdinalIgnoreCase) ? GpuArch.IntelArc : GpuArch.Inconnue;
            default: return GpuArch.Inconnue;
        }
    }

    public static string Label(GpuArch a) => a switch
    {
        GpuArch.Rdna3Apu => "RDNA 3 intégrée", GpuArch.Rdna35Apu => "RDNA 3.5 intégrée", GpuArch.Rdna2Apu => "RDNA 2 intégrée", GpuArch.Rdna4 => "RDNA 4", GpuArch.Rdna3 => "RDNA 3", GpuArch.Rdna2 => "RDNA 2",
        GpuArch.RdnaAncienne => "RDNA 1", GpuArch.Rtx40Plus => "GeForce RTX 40 / 50", GpuArch.Rtx2030 => "GeForce RTX 20 / 30", GpuArch.GeForceSansRtx => "GeForce sans RTX", GpuArch.IntelArc => "Intel Arc", _ => "Architecture non reconnue"
    };

    /// <summary>Carte à utiliser par défaut : la première vraie carte, une carte dédiée passant avant une puce intégrée.</summary>
    public static GpuInfo? Primary(IEnumerable<GpuInfo> all) => all.Where(g => !g.Software).OrderBy(g => g.Uma).ThenByDescending(g => g.DedicatedBytes).FirstOrDefault();
}
