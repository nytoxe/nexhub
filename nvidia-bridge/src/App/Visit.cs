using System.IO;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace NvidiaBridge.App;

/// <summary>
/// Visite automatique (« --visite dossier ») utilisée par les tests : appuie sur les vraies commandes de l'interface et photographie chaque
/// page. S'arrête avec une erreur si une étape ne donne pas le résultat attendu. À lancer avec « --donnees » pour ne pas toucher aux vraies données.
/// </summary>
internal static class Visit
{
    public static async Task RunAsync(MainWindow w, MainViewModel vm, string dir, bool leaveActive)
    {
        Directory.CreateDirectory(dir); vm.Confirm = _ => true; int n = 0;
        async Task Shot(string name) { await Task.Delay(500); w.UpdateLayout(); var root = (FrameworkElement)w.Content; var b = new RenderTargetBitmap((int)root.ActualWidth, (int)root.ActualHeight, 96, 96, PixelFormats.Pbgra32); b.Render(root); var e = new PngBitmapEncoder(); e.Frames.Add(BitmapFrame.Create(b)); using var f = File.Create(Path.Combine(dir, $"{++n:00}-{name}.png")); e.Save(f); }
        void Check(bool ok, string what) { Log.Info($"Visite : {what} : {(ok ? "OK" : "ÉCHEC")}"); if (!ok) throw new InvalidOperationException($"{what} : {vm.Message}"); }

        await vm.StartAsync(); Check(vm.Bridge.Gpu is not null, "carte lue"); Check(vm.Games.Items.Count > 0, "jeu trouvé");
        vm.Page = vm.Engines; await vm.Engines.Download.RunAsync(); Check(vm.Engines.Ready, "OptiScaler téléchargé et vérifié"); await Shot("moteurs");
        if (leaveActive) { vm.Page = vm.Games; vm.Games.Selected = vm.Games.Items[0]; await vm.Games.Enable.RunAsync(); Check(vm.Games.Selected.Active, "jeu laissé activé"); return; }
        vm.Page = vm.Dashboard; await vm.Dashboard.Prove.RunAsync(); Check(vm.Dashboard.Proofs.Count == Enum.GetValues<Upscaler>().Length, "essais faits"); await Shot("tableau");
        vm.Page = vm.Games; vm.Games.Selected = vm.Games.Items[0]; await Shot("jeux");
        await vm.Games.Enable.RunAsync(); Check(vm.Games.Selected.Active, "jeu activé"); await Shot("jeux-active");
        await vm.Games.Disable.RunAsync(); Check(!vm.Games.Selected.Active, "jeu restauré");
        vm.Page = vm.Neural; await vm.Neural.Bench.RunAsync(); Check(vm.Neural.Result is not null, "mesure de vitesse"); await Shot("neuronal");
        vm.Page = vm.Perf; await Task.Delay(4000); await Shot("performances");
        vm.Page = vm.Journal; await Shot("journal");
    }
}
