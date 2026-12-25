namespace NvidiaBridge;

/// <summary>Moteur d'agrandissement qui répond aux appels DLSS du jeu.</summary>
public enum Upscaler { Fsr4Lite, Fsr31, Fsr22, Xess }
public enum FrameGenMode { Desactive, DlssgVersFsr }
/// <summary>Identité graphique annoncée AU JEU seulement. Windows, le pilote et le registre ne sont jamais modifiés.</summary>
public enum GpuIdentity { NvidiaDansLeJeu, NvidiaPourStreamline, Reelle }

public sealed class GameProfile
{
    public string GameId { get; set; } = "";
    public Upscaler Upscaler { get; set; } = Upscaler.Fsr31;
    public FrameGenMode FrameGen { get; set; }
    public GpuIdentity Identity { get; set; } = GpuIdentity.NvidiaDansLeJeu;
    public int FpsLimit { get; set; }                    // 0 = aucune
    public string? ProxyDll { get; set; }                // null = choisi automatiquement
    public bool Watermark { get; set; } = true;          // affiche en jeu le modèle FSR 4 réellement utilisé
    public string? ExePath { get; set; }                 // exécutable choisi à la main

    public GameProfile Clone() => (GameProfile)MemberwiseClone();
    public void Validate()
    {
        if (!Enum.IsDefined(Upscaler) || !Enum.IsDefined(FrameGen) || !Enum.IsDefined(Identity)) throw new BridgeException("Profil invalide.");
        if (FpsLimit is not 0 and (< 20 or > 500)) throw new BridgeException("La limite d'images par seconde doit être entre 20 et 500 (0 = aucune).");
        if (ProxyDll is not null && !OptiScalerEngine.ProxyNames.Contains(ProxyDll)) throw new BridgeException("Nom de DLL non pris en charge.");
        if (FrameGen != FrameGenMode.Desactive && Identity == GpuIdentity.Reelle) throw new BridgeException("La traduction DLSS Frame Generation exige d'annoncer une carte NVIDIA au jeu.");
    }
}

public static class Labels
{
    public static string Of(Upscaler u) => u switch { Upscaler.Fsr4Lite => "FSR 4 (modèle INT8 Lite)", Upscaler.Fsr31 => "FSR 3.1", Upscaler.Fsr22 => "FSR 2.2", _ => "XeSS" };
    public static string Of(FrameGenMode f) => f == FrameGenMode.Desactive ? "Désactivée" : "DLSS-G traduite vers FSR Frame Generation";
    public static string Of(GpuIdentity i) => i switch { GpuIdentity.NvidiaDansLeJeu => "NVIDIA, dans ce jeu seulement", GpuIdentity.NvidiaPourStreamline => "NVIDIA, pour Streamline seulement", _ => "Identité réelle" };
}
