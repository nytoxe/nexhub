using System.ComponentModel;
using System.Globalization;
using System.Runtime.CompilerServices;
using System.Windows;
using System.Windows.Data;
using System.Windows.Input;

namespace NvidiaBridge.App;

public abstract class Observable : INotifyPropertyChanged
{
    public event PropertyChangedEventHandler? PropertyChanged;
    protected void Raise([CallerMemberName] string? name = null) => PropertyChanged?.Invoke(this, new(name));
    protected bool Set<T>(ref T field, T value, [CallerMemberName] string? name = null) { if (EqualityComparer<T>.Default.Equals(field, value)) return false; field = value; Raise(name); return true; }
}

/// <summary>Commande asynchrone : une seule exécution à la fois, erreurs affichées dans le bandeau.</summary>
public sealed class Command(MainViewModel main, Func<object?, Task> run, Func<bool>? can = null, string? busy = null) : ICommand
{
    public event EventHandler? CanExecuteChanged { add => CommandManager.RequerySuggested += value; remove => CommandManager.RequerySuggested -= value; }
    public bool CanExecute(object? p) => (busy is null || main.Busy is null) && (can?.Invoke() ?? true);
    public async void Execute(object? p) => await RunAsync(p);
    public async Task RunAsync(object? p = null)
    {
        if (busy is not null) main.Busy = busy;
        try { await run(p); }
        catch (OperationCanceledException) { }
        catch (BridgeException e) { Log.Warn(e.Message); main.Show(e.Message, true); }
        catch (Exception e) { Log.Error("Erreur inattendue", e); main.Show($"Erreur inattendue : {e.Message} (détails dans le journal)", true); }
        finally { if (busy is not null) main.Busy = null; CommandManager.InvalidateRequerySuggested(); }
    }
}

public sealed class LabelConverter : IValueConverter
{
    public object Convert(object? v, Type t, object p, CultureInfo c) => v switch { Upscaler u => Labels.Of(u), FrameGenMode f => Labels.Of(f), GpuIdentity i => Labels.Of(i), Store s => s == Store.Manuel ? "Ajouté" : s.ToString(), 0 => "Sans limite", null => "", _ => v.ToString()! };
    public object ConvertBack(object v, Type t, object p, CultureInfo c) => Binding.DoNothing;
}
public sealed class ToneConverter : IValueConverter
{
    public object Convert(object? v, Type t, object p, CultureInfo c) => Application.Current.Resources[v switch
    {
        Support.Natif or Evidence.Demontre or true => "Good", Support.Traduction => "Info", Support.Alternative or Evidence.NonVerifie => "Warn", Support.Impossible or Evidence.Echec or false => "Bad", _ => "Muted"
    }];
    public object ConvertBack(object v, Type t, object p, CultureInfo c) => Binding.DoNothing;
}
/// <summary>Visible si la valeur est vraie, non nulle et non vide. Paramètre « non » : l'inverse.</summary>
public sealed class VisibleConverter : IValueConverter
{
    public object Convert(object? v, Type t, object? p, CultureInfo c) => (v switch { null or false or "" or 0 => false, _ => true }) == (p as string != "non") ? Visibility.Visible : Visibility.Collapsed;
    public object ConvertBack(object v, Type t, object p, CultureInfo c) => Binding.DoNothing;
}
