using System.Text.Json;

namespace NvidiaBridge.Tests;

public class GpuTests
{
    [Theory]
    [InlineData("AMD Radeon 780M Graphics", 0x15BFu, GpuArch.Rdna3Apu)]
    [InlineData("AMD Radeon(TM) Graphics", 0x1900u, GpuArch.Rdna3Apu)] // nom générique : reconnu par son identifiant
    [InlineData("AMD Radeon 890M Graphics", 0x150Eu, GpuArch.Rdna35Apu)]
    [InlineData("AMD Radeon RX 7800 XT", 0x747Eu, GpuArch.Rdna3)]
    [InlineData("AMD Radeon RX 9070 XT", 0x7550u, GpuArch.Rdna4)]
    [InlineData("AMD Radeon RX 580", 0x67DFu, GpuArch.Inconnue)]
    public void Reconnait_les_puces_AMD(string name, uint id, GpuArch expected) => Assert.Equal(expected, new GpuInfo { Name = name, VendorId = 0x1002, DeviceId = id }.Arch);

    [Fact] public void Lit_la_sortie_de_la_sonde_et_ignore_le_bruit()
    {
        var s = Probe.Parse("[info] bruit du moteur\r\n{\"stage\":\"adapter\",\"ok\":true,\"index\":1,\"name\":\"AMD Radeon 780M Graphics\",\"vendorId\":4098,\"deviceId\":5567,\"d3d12\":true,\"uma\":true,\"sharedBytes\":17179869184}\n{\"stage\":\"adapter\",\"ok\":true,\"vendorId\":5140,\"software\":false}\n{cassé\n{\"stage\":\"done\",\"ok\":true}");
        var g = Probe.ReadGpus(s); Assert.Equal(2, g.Count); Assert.Equal(GpuArch.Rdna3Apu, g[0].Arch); Assert.Equal(17179869184ul, g[0].SharedBytes);
        Assert.Equal(GpuVendor.Logiciel, g[1].Vendor); Assert.Same(g[0], GpuCatalog.Primary(g)); // la carte logicielle Microsoft n'est jamais prise pour une vraie
    }
    [Fact] public void Un_plantage_nest_jamais_une_reussite()
    {
        var p = Probe.BuildProof(Probe.Parse("{\"stage\":\"ngx\",\"ok\":true}\n{\"stage\":\"crash\",\"ok\":false,\"error\":\"Plantage X\"}"), 4, Samples.R780M, "m", Upscaler.Fsr31); Assert.False(p.Success); Assert.Equal("Plantage X", p.Error); Assert.Equal("ngx", p.LastStage);
        p = Probe.BuildProof([], -1, Samples.R780M, "m", Upscaler.Fsr31); Assert.False(p.Success); Assert.NotNull(p.Error);
    }
}

public class FeatureTests
{
    private static FeatureStatus F(List<FeatureStatus> l, Feature f) => l.Single(x => x.Feature == f);

    [Fact] public void Sans_essai_rien_nest_demontre() => Assert.DoesNotContain(CapabilityEvaluator.Evaluate(Samples.R780M, []), f => f.Evidence == Evidence.Demontre);
    [Fact] public void La_780M_ne_promet_ni_NR_ni_RR()
    {
        var l = CapabilityEvaluator.Evaluate(Samples.R780M, [Samples.Proof(Upscaler.Fsr31, 1.5)]);
        Assert.Equal((Support.Alternative, Evidence.NonVerifie), (F(l, Feature.NeuralRendering).Support, F(l, Feature.NeuralRendering).Evidence)); Assert.Equal(Support.Impossible, F(l, Feature.RayReconstruction).Support);
        Assert.Equal((Support.Traduction, Evidence.Demontre), (F(l, Feature.SuperResolution).Support, F(l, Feature.SuperResolution).Evidence)); Assert.NotEqual(Evidence.Demontre, F(l, Feature.FrameGeneration).Evidence);
    }
    [Fact] public void Une_preuve_ne_vaut_que_pour_sa_carte_et_son_pilote()
    {
        var p = Samples.Proof(Upscaler.Fsr31, 1.5);
        Assert.NotEqual(Evidence.Demontre, F(CapabilityEvaluator.Evaluate(Samples.R780M with { Driver = "33.0" }, [p]), Feature.SuperResolution).Evidence);
        Assert.Equal(Evidence.Echec, F(CapabilityEvaluator.Evaluate(Samples.R780M, [p with { Success = false, Error = "x" }]), Feature.SuperResolution).Evidence);
    }
    [Fact] public void Rendu_logiciel_tout_est_impossible() => Assert.All(CapabilityEvaluator.Evaluate(new() { Software = true, D3d12 = true }, []), f => Assert.Equal(Support.Impossible, f.Support));
    [Fact] public void Un_jeu_avec_anti_triche_est_bloque()
    {
        var a = new GameAnalysis { Game = new("g", "G", Store.Steam, "/g"), ExePath = "/g/g.exe", Is64 = true, Files = [new("nvngx_dlss.dll", "/g/nvngx_dlss.dll", null, "DLSS")], AntiCheats = ["BattlEye"] };
        Assert.Equal(Support.Impossible, F(CapabilityEvaluator.ForGame(Samples.R780M, [], a, null), Feature.SuperResolution).Support);
        a = a with { AntiCheats = [] }; Assert.Equal(Evidence.NonVerifie, F(CapabilityEvaluator.ForGame(Samples.R780M, [Samples.Proof(Upscaler.Fsr31, 1)], a, null), Feature.SuperResolution).Evidence);
        var log = InGameProof.Parse("[22:18:53.9] [I] NVSDK_NGX_D3D12_CreateFeature Creating new xess upscaler", DateTime.Now);
        Assert.Equal(Evidence.Demontre, F(CapabilityEvaluator.ForGame(Samples.R780M, [], a, log), Feature.SuperResolution).Evidence);
    }
}

public class EngineTests
{
    // Extraits réels d'OptiScaler 0.9.5.
    private const string Ini = "; commentaire = conservé\r\n[Upscalers]\r\nDx11Upscaler=auto\r\nDx12Upscaler=auto\r\n[FrameGen]\r\nEnabled=auto\r\nFGInput=auto\r\nFGOutput=auto\r\n[Framerate]\r\nFramerateLimit=auto\r\n[FSR]\r\nFsr4Update=auto\r\nFsr4ForceEnableInt8=auto\r\nFsr4EnableWatermark=auto\r\n[Spoofing]\r\nStreamlineSpoofing=auto\r\nDxgi=auto\r\n[Log]\r\nLogToFile=auto\r\nLogLevel=auto\r\n";

    [Fact] public void Regle_FSR4_Lite_pour_une_780M()
    {
        var f = new IniFile(OptiScalerEngine.Configure(Ini, new() { Upscaler = Upscaler.Fsr4Lite, FpsLimit = 57 }, GpuArch.Rdna3Apu));
        Assert.Equal("fsr31", f.Get("Upscalers", "Dx12Upscaler")); Assert.Equal("true", f.Get("FSR", "Fsr4Update")); Assert.Equal("3", f.Get("FSR", "Fsr4ForceEnableInt8")); Assert.Equal("57.0", f.Get("Framerate", "FramerateLimit")); Assert.Equal("nofg", f.Get("FrameGen", "FGInput"));
        Assert.StartsWith("; commentaire = conservé\r\n", f.ToString()); Assert.Equal(Ini.Count(c => c == '\r'), f.ToString().Count(c => c == '\r'));
    }
    [Fact] public void Identite_reelle_naffiche_aucune_carte_NVIDIA() { var f = new IniFile(OptiScalerEngine.Configure(Ini, new() { Identity = GpuIdentity.Reelle }, GpuArch.Rdna3Apu)); Assert.Equal("false", f.Get("Spoofing", "Dxgi")); Assert.Equal("false", f.Get("Spoofing", "StreamlineSpoofing")); }
    [Fact] public void Refuse_une_cle_inconnue_au_lieu_de_linventer() => Assert.Throws<BridgeException>(() => OptiScalerEngine.Configure(Ini.Replace("Fsr4ForceEnableInt8", "AutreCle"), new() { Upscaler = Upscaler.Fsr4Lite }, GpuArch.Rdna3Apu));
    [Fact] public void Profil_incoherent_refuse() { Assert.Throws<BridgeException>(() => new GameProfile { FpsLimit = 5 }.Validate()); Assert.Throws<BridgeException>(() => new GameProfile { ProxyDll = "../x.dll" }.Validate()); Assert.Throws<BridgeException>(() => new GameProfile { FrameGen = FrameGenMode.DlssgVersFsr, Identity = GpuIdentity.Reelle }.Validate()); }
    [Fact] public void Archive_falsifiee_refusee() { using var t = new TempDir(); var e = new OptiScalerEngine(new(t["app"])); Assert.Throws<BridgeException>(() => e.InstallArchive(t.Write("faux.7z", "pas la bonne archive"))); Assert.Null(e.InstalledVersion); }
    [Fact] public void Le_repli_silencieux_est_detecte()
    {
        var p = InGameProof.Parse("[1] [I] X Creating new fsr31 upscaler\n[1] [I] FFX upscaler [0]: 4.1.2, id: 1\n[1] [E] CreateFeature CreateFeature failed, returning to FSR 2.1.2 upscaler\n[1] [I] Creating new fsr21 upscaler", DateTime.Now);
        Assert.Equal("fsr21", p.Upscaler); Assert.NotNull(p.Mismatch(Upscaler.Fsr31)); Assert.Single(p.Errors);
        p = InGameProof.Parse("Creating new fsr31 upscaler\nFFX upscaler [0]: 4.1.2, id: 1\nFFX upscaler [1]: 3.1.6, id: 2", DateTime.Now); Assert.Null(p.Mismatch(Upscaler.Fsr4Lite)); Assert.NotNull(p.Mismatch(Upscaler.Fsr31)); Assert.Equal("FSR 4.1.2", p.EngineLabel);
        p = InGameProof.Parse("Creating new fsr31 upscaler\nFFX upscaler [0]: 3.1.6, id: 2", DateTime.Now); Assert.NotNull(p.Mismatch(Upscaler.Fsr4Lite)); Assert.Null(p.Mismatch(Upscaler.Fsr31));
        Assert.False(InGameProof.Parse("[1] [I] chargé", DateTime.Now).DlssCalled);
    }
}

public class TransactionTests
{
    private static (TempDir, FileTransaction) New() { var t = new TempDir(); t.Write("jeu/jeu.exe", "exe"); t.Write("jeu/dxgi.dll", "original"); return (t, new(t["app"])); }
    private static InstallItem I(string target, string content, bool cfg = false) => new(target, null, System.Text.Encoding.UTF8.GetBytes(content), cfg);

    [Fact] public void Installer_puis_restaurer_rend_le_jeu_identique()
    {
        var (t, x) = New(); using var _ = t; var before = t.Snapshot("jeu");
        x.Install("g", "G", t["jeu"], "m", [I("dxgi.dll", "neuf"), I("a/b/c.dll", "c"), I("m.ini", "x=1", true)], ["m.log"]); Assert.Equal("neuf", File.ReadAllText(t["jeu/dxgi.dll"]));
        t.Write("jeu/m.log", "journal"); t.Write("jeu/m.ini", "x=2 modifié en jeu"); var m = x.Restore(x.Active("g")!); Assert.Empty(m.Conflicts); Assert.Equal(before, t.Snapshot("jeu")); Assert.Null(x.Active("g"));
        Assert.Single(Directory.GetFiles(t["app"], "*.tes-reglages", SearchOption.AllDirectories));
    }
    [Fact] public void Une_mise_a_jour_du_jeu_nest_jamais_ecrasee()
    {
        var (t, x) = New(); using var _ = t; var m = x.Install("g", "G", t["jeu"], "m", [I("dxgi.dll", "neuf")]); t.Write("jeu/dxgi.dll", "version 2 du jeu"); x.Restore(m); Assert.Single(m.Conflicts); Assert.Equal("version 2 du jeu", File.ReadAllText(t["jeu/dxgi.dll"]));
    }
    [Fact] public void Echec_en_cours_de_route_tout_est_annule()
    {
        var (t, x) = New(); using var _ = t; var before = t.Snapshot("jeu"); Assert.Throws<BridgeException>(() => x.Install("g", "G", t["jeu"], "m", [I("dxgi.dll", "neuf"), I("n/x.dll", "x"), new("z.dll", t["absent"])])); Assert.Equal(before, t.Snapshot("jeu")); Assert.Null(x.Active("g"));
    }
    [Fact] public void Coupure_de_courant_reparee_au_demarrage()
    {
        var (t, x) = New(); using var _ = t; var before = t.Snapshot("jeu"); var m = x.Install("g", "G", t["jeu"], "m", [I("dxgi.dll", "neuf"), I("b.dll", "b")]);
        m.State = BackupState.EnCours; Json.Save(Path.Combine(t["app"], m.Id, "sauvegarde.json"), m); t.Write("jeu/dxgi.dll", "ne"); // écriture coupée en plein milieu
        Assert.Single(new FileTransaction(t["app"]).RecoverInterrupted()); Assert.Equal(before, t.Snapshot("jeu"));
    }
    [Theory] [InlineData("../dehors.dll")] [InlineData("a/../../dehors.dll")] [InlineData("/etc/x")] [InlineData("C:\\Windows\\x.dll")] [InlineData("")]
    public void Refuse_de_sortir_du_dossier_du_jeu(string target) { var (t, x) = New(); using var _ = t; Assert.Throws<BridgeException>(() => x.Install("g", "G", t["jeu"], "m", [I(target, "x")])); Assert.Empty(x.All()); }
    [Fact] public void Pas_de_double_installation() { var (t, x) = New(); using var _ = t; x.Install("g", "G", t["jeu"], "m", [I("a.dll", "a")]); Assert.Throws<BridgeException>(() => x.Install("g", "G", t["jeu"], "m", [I("a.dll", "b")])); Assert.Throws<BridgeException>(() => x.Install("autre", "H", t["jeu"], "m", [I("a.dll", "b")])); }
    [Fact] public void Sauvegarde_abimee_signalee() { var (t, x) = New(); using var _ = t; var m = x.Install("g", "G", t["jeu"], "m", [I("dxgi.dll", "neuf")]); File.WriteAllText(Path.Combine(t["app"], m.Id, m.Entries[0].Backup!), "abîmé"); x.Restore(m); Assert.Single(m.Conflicts); }
}

public class GameTests
{
    [Fact] public void Lit_Steam_et_Epic()
    {
        using var t = new TempDir(); t.Write("steam/steamapps/libraryfolders.vdf", $"\"path\"  \"{t["lib2"].Replace("\\", "\\\\")}\""); Directory.CreateDirectory(t["lib2/steamapps/common/Jeu"]);
        t.Write("lib2/steamapps/appmanifest_42.acf", "\"appid\" \"42\"\n\"name\" \"Mon Jeu\"\n\"installdir\" \"Jeu\""); t.Write("lib2/steamapps/appmanifest_43.acf", "\"appid\" \"43\"\n\"name\" \"Absent\"\n\"installdir\" \"Rien\"");
        Assert.Equal("steam:42", Assert.Single(GameScanner.ScanSteam(t["steam"])).Id); Assert.Empty(GameScanner.ScanSteam(t["nulle-part"]));
        Directory.CreateDirectory(t["epic/Jeu"]); t.Write("m/a.item", JsonSerializer.Serialize(new { DisplayName = "E", AppName = "e1", InstallLocation = t["epic/Jeu"] })); t.Write("m/b.item", "{cassé"); Assert.Equal("epic:e1", Assert.Single(GameScanner.ScanEpic(t["m"])).Id);
    }
    [Fact] public void Analyse_un_jeu_Unreal()
    {
        using var t = new TempDir(); t.Write("Engine/Binaries/x.txt", ""); t.Write("Lanceur.exe", FakePe.Make()); t.Write("CrashReportClient.exe", FakePe.Make(["d3d12.dll"]));
        var exe = t.Write("Jeu/Binaries/Win64/Jeu-Win64-Shipping.exe", FakePe.Make(["KERNEL32.dll", "d3d11.dll"], text: "charge d3d12.dll a la demande")); t.Write("Engine/Plugins/nvngx_dlss.dll", FakePe.Make([], new(310, 1, 0, 0), dll: true)); t.Write("Engine/Plugins/sl.dlss_g.dll", FakePe.Make([], new(2, 7, 0, 0), dll: true)); t.Write("Engine/Plugins/sl.interposer.dll", FakePe.Make([], new(1, 5, 0, 0), dll: true));
        var a = GameAnalyzer.Analyze(new("g", "Jeu", Store.Steam, t.Path)); Assert.Equal(exe, a.ExePath); Assert.Equal(GameEngine.Unreal, a.Engine); Assert.Equal((ApiEvidence.Import, ApiEvidence.Texte, ApiEvidence.Absente), (a.Dx11, a.Dx12, a.Vulkan));
        Assert.True(a.HasDlss && a.HasDlssG && a.Is64); Assert.Equal(new Version(310, 1, 0, 0), a.Find("nvngx_dlss.dll")!.Version); Assert.False(CapabilityEvaluator.FrameGenPossible(a, out var why)); Assert.Contains("Streamline 1.5", why);
    }
    [Fact] public void Unity_api_trouvee_dans_UnityPlayer() { using var t = new TempDir(); t.Write("Jeu.exe", FakePe.Make(["UnityPlayer.dll"])); t.Write("UnityPlayer.dll", FakePe.Make(["d3d11.dll", "d3d12.dll"], dll: true)); var a = GameAnalyzer.Analyze(new("g", "Jeu", Store.Manuel, t.Path)); Assert.Equal((GameEngine.Unity, ApiEvidence.Import), (a.Engine, a.Dx12)); }
    [Theory] [InlineData("EasyAntiCheat/x.dll")] [InlineData("BattlEye/BEClient_x64.dll")] [InlineData("sub/start_protected_game.exe")] [InlineData("EAAntiCheat.GameServiceLauncher.exe")]
    public void Anti_triche_bloque_linstallation(string file)
    {
        using var t = new TempDir(); using var app = new TempDir(); t.Write("Jeu.exe", FakePe.Make(["d3d12.dll"])); t.Write("nvngx_dlss.dll", FakePe.Make(dll: true)); t.Write(file, "x"); var b = new Bridge(new(app.Path), "absent", new FakeVerifier(true, "NVIDIA Corporation"));
        var a = b.Analyze(new("g", "Jeu", Store.Manuel, t.Path)); Assert.NotEmpty(a.AntiCheats); Assert.Contains("bannir", Assert.Throws<BridgeException>(() => b.Enable(a, b.ProfileFor(a))).Message);
    }
    [Fact] public void Fichiers_illisibles_sans_plantage() { using var t = new TempDir(); t.Write("Jeu.exe", "pas un exe"); t.Write("nvngx_dlss.dll", [0x4D, 0x5A, 0xFF, 0xFF]); var a = GameAnalyzer.Analyze(new("g", "Jeu", Store.Manuel, t.Path)); Assert.False(a.Is64); Assert.Null(a.Find("nvngx_dlss.dll")!.Version); }
    [Fact] public void Texte_a_cheval_sur_deux_blocs() { using var t = new TempDir(); var d = new byte[(4 << 20) + 100]; System.Text.Encoding.Unicode.GetBytes("d3d12.dll").CopyTo(d, (4 << 20) - 7); Assert.Contains("d3d12.dll", PeFile.FindStrings(t.Write("x.bin", d), "d3d12.dll", "vulkan-1.dll")); }
    [Fact] public void La_vraie_sonde_est_un_PE_valide() { var pe = PeFile.TryRead(Path.Combine(AppContext.BaseDirectory, "nvbridge-probe.exe"))!; Assert.True(pe.Is64); Assert.Contains("dxgi.dll", pe.Imports, StringComparer.OrdinalIgnoreCase); }
}

public class RuntimeTests
{
    [Fact] public void Importe_verifie_et_detecte_une_modification()
    {
        using var t = new TempDir(); var s = new RuntimeStore(new(t["app"]), new FakeVerifier(true, "NVIDIA Corporation")); var i = s.Import(t.Write("nvngx_dlssnr.dll", FakePe.Make([], new(310, 8, 0, 0), dll: true, original: "nvngx_dlssnr.dll")), "test");
        Assert.Equal(new Version(310, 8, 0, 0), i.Version); Assert.True(Assert.Single(s.List()).SignatureValid); File.AppendAllText(i.Path, "x"); var bad = Assert.Single(s.List()); Assert.False(bad.SignatureValid); Assert.Contains("Modifiée", bad.SignatureDetail); s.Remove(bad); Assert.Empty(s.List());
    }
    [Fact] public void Refuse_non_signe_faux_signataire_et_nom_inconnu()
    {
        using var t = new TempDir(); var f = t.Write("nvngx_dlss.dll", FakePe.Make([], new(310, 1, 0, 0), dll: true)); Assert.Throws<BridgeException>(() => new RuntimeStore(new(t["a"]), new FakeVerifier(false, null)).Import(f, "")); Assert.Throws<BridgeException>(() => new RuntimeStore(new(t["a"]), new FakeVerifier(true, "Quelqu'un")).Import(f, ""));
        Assert.Throws<BridgeException>(() => new RuntimeStore(new(t["a"]), new FakeVerifier(true, "NVIDIA Corporation")).Import(t.Write("autre.dll", FakePe.Make(dll: true)), ""));
    }
    [Theory] [InlineData("310.7.9.0", "Trop ancienne")] [InlineData("310.8.0.0", "310.9.16.0 minimum")] [InlineData("310.9.16.0", "compris")]
    public void Compatibilite_NR(string v, string expected) => Assert.Contains(expected, RuntimeStore.Compat("nvngx_dlssnr.dll", Version.Parse(v)));
}

public class AdvisorTests
{
    private static Advice A(int fps, params TranslationProof[] p) => Advisor.Recommend(Samples.R780M, 1920, 1080, fps, 60, p);
    [Fact] public void Mesure_locale_prioritaire() { var a = A(60, Samples.Proof(Upscaler.Fsr4Lite, 3)); Assert.True(a.Measured); Assert.Equal(Upscaler.Fsr4Lite, a.Upscaler); Assert.Equal((960, 540), (a.RenderW, a.RenderH)); }
    [Fact] public void FSR4_trop_cher_donne_FSR31() => Assert.Equal(Upscaler.Fsr31, A(60, Samples.Proof(Upscaler.Fsr4Lite, 9)).Upscaler);
    [Fact] public void Estimation_signalee_comme_telle() { var a = A(60); Assert.False(a.Measured); Assert.Contains(a.Reasons, r => r.Contains("pas de ton PC")); }
    [Fact] public void Essai_FSR4_rate_jamais_conseille() => Assert.Equal(Upscaler.Fsr31, A(30, Samples.Proof(Upscaler.Fsr4Lite, 1, false)).Upscaler);
}

public class NeuralTests
{
    private static NeuralImage Img() { var r = new Random(1); return new(40, 24, [.. Enumerable.Range(0, 3 * 40 * 24).Select(_ => (float)r.NextDouble())]); }
    private static string Model(string n) => Path.Combine(AppContext.BaseDirectory, "modeles", n);
    [Fact] public void La_charge_ne_change_pas_limage() { using var b = new OnnxBackend(Model("charge.onnx"), null); var i = Img(); var r = b.Run(i, 3); Assert.Equal(i.Data, r.Image.Data); Assert.Equal("Processeur", r.Device); Assert.True(r.MedianMs > 0); }
    [Fact] public void La_nettete_change_limage_et_reste_bornee() { using var b = new OnnxBackend(Model("nettete.onnx"), null); var i = Img(); var r = b.Run(i); Assert.NotEqual(i.Data, r.Image.Data); Assert.All(r.Image.Data, v => Assert.InRange(v, 0, 1)); }
    [Fact] public void Carte_absente_repli_annonce() { using var b = new OnnxBackend(Model("nettete.onnx"), new GpuInfo { Software = true }); Assert.Equal("Processeur", b.Device); Assert.NotNull(b.FallbackReason); }
    [Fact] public void Modele_invalide_refuse() { using var t = new TempDir(); Assert.Throws<BridgeException>(() => new OnnxBackend(t.Write("x.onnx", "non"), null)); }
    [Fact] public void Aller_retour_pixels() { byte[] px = [10, 20, 30, 255, 200, 100, 0, 255]; Assert.Equal(px, NeuralImage.FromBgra(px, 2, 1, 8).ToBgra()); }
}

public class ShaderCacheTests { [Fact] public void Croissance_du_cache_signalee() { using var t = new TempDir(); t.Write("c/a", new byte[1000]); var w = new ShaderCacheWatcher([t["c"]]); Assert.False(w.Sample(true).Compiling); t.Write("c/b", new byte[200_000]); Assert.True(w.Sample(true).Compiling); Assert.False(w.Sample(true).Compiling); } }
