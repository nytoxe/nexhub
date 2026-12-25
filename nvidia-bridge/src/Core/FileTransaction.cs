namespace NvidiaBridge;

public enum BackupState { EnCours, Installe, Restaure }

public sealed class BackupEntry
{
    public string Path { get; set; } = "";              // relatif au dossier du jeu
    public string? Backup { get; set; }                 // copie de l'original, relative au dossier de sauvegarde ; null = le fichier n'existait pas
    public string? OriginalSha256 { get; set; }
    public string InstalledSha256 { get; set; } = "";
    public bool Config { get; set; }                    // réglages : le moteur a le droit de les réécrire
}

public sealed class BackupManifest
{
    public string Id { get; set; } = "";
    public string GameId { get; set; } = "";
    public string GameName { get; set; } = "";
    public string Root { get; set; } = "";
    public string Engine { get; set; } = "";
    public DateTime Created { get; set; }
    public BackupState State { get; set; }
    public List<BackupEntry> Entries { get; set; } = [];
    public List<string> CreatedDirs { get; set; } = [];
    public List<string> Generated { get; set; } = [];   // journaux créés par le moteur pendant le jeu, à effacer à la restauration
    public List<string> Conflicts { get; set; } = [];
}

/// <param name="Target">Chemin relatif au dossier du jeu.</param>
/// <param name="Source">Fichier à copier, ou null si <paramref name="Content"/> est fourni.</param>
public sealed record InstallItem(string Target, string? Source, byte[]? Content = null, bool Config = false);

/// <summary>
/// Installation réversible. Chaque original est copié et vérifié AVANT d'être remplacé, et le journal est écrit sur le disque avant chaque
/// modification : une coupure de courant au pire moment reste annulable (voir <see cref="RecoverInterrupted"/>).
/// </summary>
public sealed class FileTransaction(string backupRoot)
{
    private const string ManifestName = "sauvegarde.json";
    private string Dir(string id) => Path.Combine(backupRoot, id);
    private void Save(BackupManifest m) => Json.Save(Path.Combine(Dir(m.Id), ManifestName), m);

    public IEnumerable<BackupManifest> All() => Directory.Exists(backupRoot)
        ? Directory.GetDirectories(backupRoot).Select(d => Json.Load<BackupManifest>(Path.Combine(d, ManifestName))).OfType<BackupManifest>().OrderByDescending(m => m.Created) : [];
    public BackupManifest? Active(string gameId) => All().FirstOrDefault(m => m.GameId == gameId && m.State != BackupState.Restaure);

    public BackupManifest Install(string gameId, string gameName, string root, string engine, IReadOnlyList<InstallItem> items, IReadOnlyList<string>? generated = null)
    {
        root = Path.GetFullPath(root);
        if (!Directory.Exists(root)) throw new BridgeException("Le dossier du jeu n'existe plus.");
        if (Active(gameId) is not null) throw new BridgeException("Une installation est déjà active pour ce jeu. Restaure-la d'abord.");
        if (All().Any(x => x.State != BackupState.Restaure && string.Equals(x.Root, root, StringComparison.OrdinalIgnoreCase))) throw new BridgeException("Un autre jeu enregistré utilise déjà ce dossier.");
        foreach (var i in items) Resolve(root, i.Target); // refuse tout chemin hors du jeu avant de toucher à quoi que ce soit

        var m = new BackupManifest { Id = $"{DateTime.Now:yyyyMMdd-HHmmss}-{Guid.NewGuid():N}"[..24], GameId = gameId, GameName = gameName, Root = root, Engine = engine, Created = DateTime.Now, State = BackupState.EnCours,
            Generated = [.. (generated ?? []).Where(g => !File.Exists(Resolve(root, g)))] };
        Directory.CreateDirectory(Dir(m.Id)); Save(m);
        try
        {
            foreach (var item in items)
            {
                var target = Resolve(root, item.Target); var entry = new BackupEntry { Path = item.Target, Config = item.Config };
                if (File.Exists(target))
                {
                    entry.OriginalSha256 = Hash.Sha256(target); entry.Backup = $"f{m.Entries.Count:D3}.orig"; var copy = Path.Combine(Dir(m.Id), entry.Backup);
                    File.Copy(target, copy); if (Hash.Sha256(copy) != entry.OriginalSha256) throw new IOException($"Copie de sauvegarde incorrecte : {item.Target}");
                }
                var tmp = Path.Combine(Dir(m.Id), "nouveau.tmp");
                if (item.Content is { } bytes) File.WriteAllBytes(tmp, bytes); else File.Copy(item.Source!, tmp, true);
                entry.InstalledSha256 = Hash.Sha256(tmp);
                for (var d = Path.GetDirectoryName(target)!; !Directory.Exists(d); d = Path.GetDirectoryName(d)!) m.CreatedDirs.Add(Path.GetRelativePath(root, d));
                m.Entries.Add(entry); Save(m); // le journal précède toujours l'écriture
                Directory.CreateDirectory(Path.GetDirectoryName(target)!);
                File.Copy(tmp, target, true); File.Delete(tmp);
                if (Hash.Sha256(target) != entry.InstalledSha256) throw new IOException($"Écriture incorrecte : {item.Target}");
            }
            m.State = BackupState.Installe; Save(m); Log.Info($"Installé : {gameName}, {m.Entries.Count} fichiers, sauvegarde {m.Id}"); return m;
        }
        catch (Exception e)
        {
            Log.Error($"Installation interrompue pour {gameName}, retour en arrière.", e);
            try { Restore(m); } catch (Exception r) { Log.Error("Le retour en arrière a échoué ; il sera retenté au prochain démarrage.", r); throw new BridgeException($"Installation interrompue et retour en arrière incomplet. Ferme le jeu puis relance NVIDIA Bridge. Sauvegarde : {Dir(m.Id)}", e); }
            throw e switch
            {
                UnauthorizedAccessException => new BridgeException("Windows refuse l'écriture dans le dossier du jeu. Ferme le jeu, ou relance NVIDIA Bridge en tant qu'administrateur. Rien n'a été modifié.", e),
                IOException => new BridgeException($"Écriture impossible ({e.Message}). Ferme le jeu et réessaie. Rien n'a été modifié.", e),
                _ => e is BridgeException ? e : new BridgeException($"Installation annulée : {e.Message}. Rien n'a été modifié.", e)
            };
        }
    }

    /// <summary>Remet les fichiers d'origine. Un fichier changé par une mise à jour du jeu n'est jamais écrasé : il est signalé dans Conflicts.</summary>
    public BackupManifest Restore(BackupManifest m)
    {
        if (m.State == BackupState.Restaure) return m;
        if (!Directory.Exists(m.Root)) { m.State = BackupState.Restaure; m.Conflicts = ["Le jeu a été désinstallé : rien à restaurer."]; Save(m); return m; }
        m.Conflicts = [];
        try
        {
            foreach (var e in Enumerable.Reverse(m.Entries))
            {
                var target = Resolve(m.Root, e.Path); string? now = File.Exists(target) ? Hash.Sha256(target) : null;
                if (now == e.OriginalSha256) continue; // déjà d'origine (ou déjà absent)
                if (now is not null && now != e.InstalledSha256)
                {
                    // Une copie interrompue laisse un fichier partiel : en cours d'installation, c'est forcément le nôtre.
                    if (!e.Config && m.State == BackupState.Installe) { m.Conflicts.Add($"{e.Path} : modifié depuis l'installation (mise à jour du jeu ?), laissé tel quel."); continue; }
                    if (e.Config) File.Copy(target, Path.Combine(Dir(m.Id), Path.GetFileName(e.Path) + ".tes-reglages"), true);
                }
                if (e.Backup is null) File.Delete(target);
                else
                {
                    var copy = Path.Combine(Dir(m.Id), e.Backup);
                    if (!File.Exists(copy) || Hash.Sha256(copy) != e.OriginalSha256) { m.Conflicts.Add($"{e.Path} : copie d'origine abîmée. Utilise « Vérifier les fichiers » dans Steam ou Epic."); continue; }
                    Directory.CreateDirectory(Path.GetDirectoryName(target)!); File.Copy(copy, target, true);
                }
            }
            foreach (var g in m.Generated) File.Delete(Resolve(m.Root, g) is var p && Directory.Exists(Path.GetDirectoryName(p)) ? p : Path.Combine(Dir(m.Id), "aucun"));
            foreach (var d in m.CreatedDirs.OrderByDescending(d => d.Length)) { var full = Resolve(m.Root, d); if (Directory.Exists(full) && !Directory.EnumerateFileSystemEntries(full).Any()) Directory.Delete(full); }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { Save(m); throw new BridgeException($"Restauration incomplète : ferme le jeu et réessaie ({e.Message}).", e); }
        m.State = BackupState.Restaure; Save(m); Log.Info($"Restauré : {m.GameName}, {m.Conflicts.Count} conflit(s)"); return m;
    }

    /// <summary>Au démarrage : annule les installations coupées en plein milieu.</summary>
    public List<BackupManifest> RecoverInterrupted()
    {
        var done = new List<BackupManifest>();
        foreach (var m in All().Where(m => m.State == BackupState.EnCours).ToList()) try { done.Add(Restore(m)); } catch (BridgeException e) { Log.Error($"Reprise impossible : {m.GameName}", e); }
        return done;
    }

    internal static string Resolve(string root, string relative)
    {
        if (string.IsNullOrWhiteSpace(relative) || Path.IsPathRooted(relative) || relative.Contains(':')) throw new BridgeException($"Chemin refusé : {relative}");
        var full = Path.GetFullPath(Path.Combine(root, relative.Replace('\\', Path.DirectorySeparatorChar)));
        return full.StartsWith(Path.TrimEndingDirectorySeparator(root) + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase) ? full : throw new BridgeException($"Chemin hors du dossier du jeu : {relative}");
    }
}
