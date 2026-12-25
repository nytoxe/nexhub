using System.ComponentModel;
using System.Windows;
using System.Windows.Controls;

namespace NvidiaBridge.App;

public partial class MainWindow : Window
{
    public MainWindow()
    {
        InitializeComponent();
        DataContextChanged += (_, _) => { if (Vm is { } v) v.PropertyChanged += (_, e) => { if (e.PropertyName == nameof(MainViewModel.Page)) foreach (var b in _nav) b.IsChecked = b.Tag == v.Page; }; };
    }
    private readonly List<RadioButton> _nav = [];
    private MainViewModel? Vm => DataContext as MainViewModel;
    private void OnNavLoaded(object s, RoutedEventArgs e) { var b = (RadioButton)s; if (!_nav.Contains(b)) _nav.Add(b); b.IsChecked = b.Tag == Vm?.Page; }
    private void OnNavigate(object s, RoutedEventArgs e) { if (Vm is { } v && ((RadioButton)s).Tag is PageViewModel p) v.Page = p; }

    protected override void OnClosing(CancelEventArgs e)
    {
        base.OnClosing(e);
        if (Vm?.Busy is { } b && MessageBox.Show($"Une opération est en cours : {b}\n\nFermer quand même ? Une installation interrompue sera annulée au prochain démarrage.", "NVIDIA Bridge", MessageBoxButton.YesNo, MessageBoxImage.Warning) != MessageBoxResult.Yes) e.Cancel = true;
    }
}
