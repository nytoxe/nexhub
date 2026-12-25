using System.IO;
using System.Windows;
using System.Windows.Threading;

namespace NvidiaBridge.App;

public partial class App : Application
{
    private Mutex? _single;

    protected override async void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        DispatcherUnhandledException += (_, x) => { Log.Error("Erreur non prévue", x.Exception); x.Handled = true; if (_visit is not null) { Console.Error.WriteLine(x.Exception); Shutdown(3); } else MessageBox.Show($"{x.Exception.Message}\n\nLe détail est dans le journal.", "NVIDIA Bridge", MessageBoxButton.OK, MessageBoxImage.Error); };
        TaskScheduler.UnobservedTaskException += (_, x) => { Log.Error("Tâche en erreur", x.Exception); x.SetObserved(); };
        _visit = Option(e.Args, "--visite"); var data = Option(e.Args, "--donnees");
        // Deux instances en même temps pourraient annuler l'installation l'une de l'autre.
        _single = new Mutex(true, "NvidiaBridge.Instance", out var first);
        if (!first) { if (_visit is null) MessageBox.Show("NVIDIA Bridge est déjà ouvert.", "NVIDIA Bridge"); Shutdown(1); return; }
        MainViewModel vm;
        try { vm = new(new Bridge(data is null ? AppPaths.Default : new(data), Path.Combine(AppContext.BaseDirectory, "nvbridge-probe.exe"))); }
        catch (Exception x) { Log.Error("Démarrage impossible", x); if (_visit is null) MessageBox.Show($"Démarrage impossible : {x.Message}", "NVIDIA Bridge", MessageBoxButton.OK, MessageBoxImage.Error); Shutdown(2); return; }
        if (e.Args.Contains("--restaurer-tout")) { Shutdown(RestoreAll(vm.Bridge)); return; }
        var w = new MainWindow { DataContext = vm }; MainWindow = w; w.Show();
        if (_visit is null) { await vm.StartAsync(); return; }
        try { await Visit.RunAsync(w, vm, _visit, e.Args.Contains("--laisser-active")); Shutdown(0); } catch (Exception x) { Log.Error("Visite automatique en échec", x); Shutdown(4); }
    }
    private string? _visit;
    /// <summary>Appelé par le désinstalleur : aucun jeu ne doit rester modifié sans l'application pour le restaurer. 0 = tout est propre, 5 = au moins un jeu à vérifier.</summary>
    private static int RestoreAll(Bridge b)
    {
        int code = 0;
        foreach (var m in b.Files.All().Where(m => m.State != BackupState.Restaure).ToList())
            try { if (b.Files.Restore(m).Conflicts.Count > 0) code = 5; } catch (Exception x) { Log.Error($"Restauration impossible : {m.GameName}", x); code = 5; }
        return code;
    }
    private static string? Option(string[] a, string name) { int i = Array.IndexOf(a, name); return i >= 0 && i + 1 < a.Length ? Path.GetFullPath(a[i + 1]) : null; }
}
