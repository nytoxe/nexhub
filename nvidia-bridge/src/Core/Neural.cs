using System.Diagnostics;
using Microsoft.ML.OnnxRuntime;
using Microsoft.ML.OnnxRuntime.Tensors;

namespace NvidiaBridge;

/// <summary>Image RVB, valeurs 0..1, rangée par plans (R puis V puis B).</summary>
public sealed record NeuralImage(int Width, int Height, float[] Data)
{
    public static NeuralImage FromBgra(byte[] px, int w, int h, int stride)
    {
        var d = new float[3 * w * h]; int n = w * h;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { int s = y * stride + x * 4, t = y * w + x; d[t] = px[s + 2] / 255f; d[n + t] = px[s + 1] / 255f; d[2 * n + t] = px[s] / 255f; }
        return new(w, h, d);
    }
    public byte[] ToBgra()
    {
        var o = new byte[Width * Height * 4]; int n = Width * Height; static byte B(float v) => (byte)(Math.Clamp(float.IsNaN(v) ? 0 : v, 0, 1) * 255 + 0.5f);
        for (int i = 0; i < n; i++) { o[i * 4] = B(Data[2 * n + i]); o[i * 4 + 1] = B(Data[n + i]); o[i * 4 + 2] = B(Data[i]); o[i * 4 + 3] = 255; }
        return o;
    }
}

public sealed record NeuralResult(NeuralImage Image, double MedianMs, string Device);

/// <summary>Moteur neuronal remplaçable : une future technologie = une nouvelle classe, sans toucher à l'application.</summary>
public interface INeuralBackend : IDisposable { string Device { get; } NeuralResult Run(NeuralImage input, int iterations = 1, CancellationToken ct = default); }

/// <summary>
/// Exécute un modèle ONNX image → image, sur la carte graphique (DirectML) ou à défaut sur le processeur. Travaille HORS du jeu : c'est
/// l'autre solution au DLSS Neural Rendering, pas un équivalent.
/// </summary>
public sealed class OnnxBackend : INeuralBackend
{
    private readonly InferenceSession _session; private readonly string _in, _out;
    public string Device { get; }
    public string? FallbackReason { get; }

    public OnnxBackend(string model, GpuInfo? gpu)
    {
        if (!File.Exists(model)) throw new BridgeException("Modèle introuvable.");
        try
        {
            (_session, Device, FallbackReason) = Open(model, gpu);
            if (_session.InputMetadata.Count != 1 || _session.OutputMetadata.Count < 1) throw new BridgeException("Ce modèle n'est pas « une image en entrée, une image en sortie ».");
            (_in, var mi) = _session.InputMetadata.First(); (_out, var mo) = _session.OutputMetadata.First();
            if (mi.ElementType != typeof(float) || mo.ElementType != typeof(float) || mi.Dimensions is not [_, 3 or -1, _, _]) throw new BridgeException("Format attendu : nombres décimaux, dimensions [1, 3, hauteur, largeur].");
        }
        catch (OnnxRuntimeException e) { throw new BridgeException($"Modèle ONNX refusé : {e.Message}", e); }
        catch (Exception e) when (e is DllNotFoundException or TypeInitializationException) { throw new BridgeException("Le composant ONNX Runtime est absent. Réinstalle NVIDIA Bridge.", e); }
        catch { _session?.Dispose(); throw; }
    }

    private static (InferenceSession, string, string?) Open(string model, GpuInfo? gpu)
    {
        string? why = gpu is null ? "Processeur demandé." : gpu.Software ? "Pas de vraie carte graphique." : !OperatingSystem.IsWindows() ? "DirectML n'existe que sous Windows." : null;
        if (why is null)
            try
            {
                using var o = new SessionOptions { EnableMemoryPattern = false, ExecutionMode = ExecutionMode.ORT_SEQUENTIAL }; // exigé par DirectML
                o.AppendExecutionProvider_DML(gpu!.Index); return (new InferenceSession(model, o), $"{gpu.Name} (DirectML)", null);
            }
            catch (Exception e) when (e is OnnxRuntimeException or EntryPointNotFoundException) { why = $"DirectML a refusé : {e.Message}"; Log.Warn(why); }
        using var c = new SessionOptions(); return (new InferenceSession(model, c), "Processeur", why);
    }

    public NeuralResult Run(NeuralImage img, int iterations = 1, CancellationToken ct = default)
    {
        if (img.Data.Length != 3 * img.Width * img.Height) throw new BridgeException("Image invalide.");
        var input = new[] { NamedOnnxValue.CreateFromTensor(_in, new DenseTensor<float>(img.Data, [1, 3, img.Height, img.Width])) }; var times = new List<double>(); NeuralImage? result = null;
        try
        {
            for (int i = 0; i < iterations + (iterations > 1 ? 1 : 0); i++) // plusieurs passages : le premier (préparation) n'est pas compté
            {
                ct.ThrowIfCancellationRequested(); var t = Stopwatch.StartNew(); using var r = _session.Run(input, [_out]); var tensor = r[0].AsTensor<float>(); t.Stop();
                if (iterations == 1 || i > 0) times.Add(t.Elapsed.TotalMilliseconds);
                if (tensor.Dimensions is not [1, 3, var h, var w]) throw new BridgeException("Le modèle n'a pas renvoyé une image."); result = new(w, h, tensor.ToArray());
            }
        }
        catch (OnnxRuntimeException e) { throw new BridgeException($"Le calcul a échoué : {e.Message}", e); }
        times.Sort(); return new(result!, times[times.Count / 2], Device);
    }
    public void Dispose() => _session.Dispose();
}

public sealed record NeuralModel(string File, string Name, string Description, bool BuiltIn);
public static class NeuralModels
{
    /// <summary>Modèles livrés + ceux que l'utilisateur dépose dans son dossier « modeles ».</summary>
    public static List<NeuralModel> List(string builtInDir, string userDir)
    {
        NeuralModel[] own =
        [
            new(Path.Combine(builtInDir, "nettete.onnx"), "Netteté (filtre, pas une IA)", "Renforce les détails. Sert à vérifier que le calcul sur la carte marche ; ne recrée aucun détail.", true),
            new(Path.Combine(builtInDir, "charge.onnx"), "Mesure de vitesse", "Réseau d'essai de 8 couches qui ne change pas l'image. Donne la vitesse réelle de ta carte pour ce type de calcul.", true)
        ];
        return [.. own.Where(m => File.Exists(m.File)), .. Directory.Exists(userDir) ? Directory.GetFiles(userDir, "*.onnx").Select(f => new NeuralModel(f, Path.GetFileNameWithoutExtension(f), "Modèle ajouté par toi.", false)) : []];
    }
}
