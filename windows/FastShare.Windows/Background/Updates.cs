using Velopack;
using Velopack.Sources;

namespace FastShare.Windows.Background;

/// <summary>What the Updates card in Settings shows.</summary>
public enum UpdateStage { NotInstalled, Idle, Checking, UpToDate, Downloading, Ready, Failed }

/// <summary>
/// Keeps the PC app up to date from FastShare's GitHub Releases with Velopack: checks at start and once a day while it
/// runs in the tray, downloads the new version in the background, and restarts into it when the person says so.
/// Only an installed copy updates; a copy run from a build folder says so and does nothing.
/// </summary>
public sealed class Updates
{
    public const string Repository = "https://github.com/XNova65/XNova-FastShare";
    // Null when Velopack wasn't started (tests, tools): updates are simply off then.
    private readonly UpdateManager? _manager = Create();
    private bool Installed => _manager?.IsInstalled == true;
    private UpdateInfo? _ready;
    private int _busy;

    public static Updates Shared { get; } = new();

    public UpdateStage Stage { get; private set; }
    public string? NewVersion { get; private set; }
    public int Percent { get; private set; }
    public DateTime? CheckedAt { get; private set; }
    public string? Problem { get; private set; }

    /// <summary>Raised on any change, from a background thread.</summary>
    public event Action? Changed;
    /// <summary>Raised once per version when it has been downloaded and is ready to restart into.</summary>
    public event Action<string>? ReadyToRestart;

    /// <summary>Velopack's id for this app, or null when this copy isn't installed.</summary>
    public string? AppId => Installed ? _manager!.AppId : null;

    public string CurrentVersion => Installed ? _manager!.CurrentVersion?.ToString() ?? "?" :
        typeof(Updates).Assembly.GetName().Version?.ToString(3) ?? "?";

    private Updates() => Stage = Installed ? UpdateStage.Idle : UpdateStage.NotInstalled;

    private static UpdateManager? Create()
    {
        try { return new UpdateManager(new GithubSource(Repository, null, false)); }
        catch (InvalidOperationException) { return null; }
    }

    /// <summary>Checks now; when a newer version exists, downloads it so a restart is all that's left.</summary>
    public async Task CheckAsync(bool manual)
    {
        if (!Installed || Interlocked.Exchange(ref _busy, 1) == 1) return;
        try
        {
            Set(UpdateStage.Checking);
            var info = await _manager!.CheckForUpdatesAsync().ConfigureAwait(false);
            CheckedAt = DateTime.Now;
            if (info is null) { Set(UpdateStage.UpToDate); return; }
            NewVersion = info.TargetFullRelease.Version.ToString();
            Set(UpdateStage.Downloading);
            await _manager.DownloadUpdatesAsync(info, percent => { Percent = percent; Changed?.Invoke(); }).ConfigureAwait(false);
            _ready = info;
            Set(UpdateStage.Ready);
            ReadyToRestart?.Invoke(NewVersion);
        }
        catch (System.Net.Http.HttpRequestException error) when (error.StatusCode == System.Net.HttpStatusCode.NotFound)
        {
            // GitHub says "not found" while a release is still uploading, and for a private or renamed repository:
            // the internet works, so say what can actually be wrong. The full error is kept in the log.
            AppLog.Warn("Update check: GitHub answered 404", error);
            Problem = manual ? "FastShare's releases on GitHub can't be reached. If a new version is being published, try again in a few minutes." : null;
            Set(manual ? UpdateStage.Failed : UpdateStage.Idle);
        }
        catch (Exception error) when (error is not OutOfMemoryException)
        {
            AppLog.Warn("Update check failed", error);
            Problem = manual ? "Couldn't reach GitHub. Check your internet and try again." : null;
            Set(manual ? UpdateStage.Failed : UpdateStage.Idle);
        }
        finally
        {
            Interlocked.Exchange(ref _busy, 0);
        }
    }

    /// <summary>Installs the downloaded version and starts it again (the window and tray come back by themselves).</summary>
    public void RestartIntoUpdate()
    {
        if (_ready is null || _manager is null) return;
        AppLog.Info($"Restarting into {NewVersion}");
        _manager.ApplyUpdatesAndRestart(_ready);
    }

    /// <summary>A check at start and every 24 hours after, for as long as the app runs.</summary>
    public void StartDailyChecks()
    {
        if (!Installed) return;
        _ = Task.Run(async () =>
        {
            await Task.Delay(TimeSpan.FromSeconds(20)).ConfigureAwait(false);   // let start-up and receiving settle first
            while (true)
            {
                await CheckAsync(manual: false).ConfigureAwait(false);
                await Task.Delay(TimeSpan.FromHours(24)).ConfigureAwait(false);
            }
        });
    }

    private void Set(UpdateStage stage)
    {
        Stage = stage;
        Changed?.Invoke();
    }
}
