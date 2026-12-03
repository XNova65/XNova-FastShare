using FastShare.Protocol;
using FastShare.Windows.Networking;
using Xunit;

namespace FastShare.Windows.Tests;

/// <summary>Who may lock this PC from a phone. The real LockWorkStation is never called here.</summary>
public sealed class PcLockGateTests
{
    private sealed class FakeLocker : IWorkstationLocker
    {
        public int Calls;
        public bool Works = true;
        public bool Lock() { Calls++; return Works; }
    }

    private static readonly TrustedDevice Phone = new("ab".PadRight(64, '0'), "Redmi 9 Power", DateTimeOffset.UnixEpoch);

    private readonly FakeLocker _locker = new();
    private bool _allowed = true;
    private bool _sessionLocked;
    private long _now = 100_000;

    private PcLockGate Gate() => new(_locker, () => _allowed, () => _sessionLocked, () => _now);

    [Fact]
    public void APairedPhoneLocksThePcWhenTheSwitchIsOn()
    {
        var gate = Gate();
        TrustedDevice? lockedBy = null;
        gate.Locked += device => lockedBy = device;

        var answer = gate.Request(Phone);

        Assert.True(answer.Locked);
        Assert.Null(answer.Reason);
        Assert.Equal(1, _locker.Calls);
        Assert.Equal(Phone, lockedBy);
    }

    [Fact]
    public void AStrangerIsRefusedAndNothingLocks()
    {
        var answer = Gate().Request(null);

        Assert.False(answer.Locked);
        Assert.Equal(LockPcReason.NotPaired, answer.Reason);
        Assert.Equal(0, _locker.Calls);
    }

    [Fact]
    public void AStrangerLearnsNothingAboutTheSwitch()
    {
        _allowed = false;
        Assert.Equal(LockPcReason.NotPaired, Gate().Request(null).Reason);
    }

    [Fact]
    public void WithTheSwitchOffEvenAPairedPhoneIsRefused()
    {
        _allowed = false;
        var answer = Gate().Request(Phone);

        Assert.False(answer.Locked);
        Assert.Equal(LockPcReason.Off, answer.Reason);
        Assert.Equal(0, _locker.Calls);
    }

    [Fact]
    public void ASecondRequestWithinFiveSecondsIsRefused()
    {
        var gate = Gate();
        gate.Request(Phone);
        _now += 4_999;

        var answer = gate.Request(Phone);

        Assert.False(answer.Locked);
        Assert.Equal(LockPcReason.TooSoon, answer.Reason);
        Assert.Equal(1, _locker.Calls);
    }

    [Fact]
    public void AfterFiveSecondsItMayLockAgain()
    {
        var gate = Gate();
        gate.Request(Phone);
        _now += 5_000;

        Assert.True(gate.Request(Phone).Locked);
        Assert.Equal(2, _locker.Calls);
    }

    [Fact]
    public void ASessionThatSeemsLockedIsStillLockedForReal()
    {
        // The remembered state may be stale, so Windows is asked anyway; only the notice is skipped.
        _sessionLocked = true;
        var gate = Gate();
        var raised = false;
        gate.Locked += _ => raised = true;

        var answer = gate.Request(Phone);

        Assert.True(answer.Locked);
        Assert.Equal(LockPcReason.AlreadyLocked, answer.Reason);
        Assert.Equal(1, _locker.Calls);
        Assert.False(raised);
    }

    [Fact]
    public void WhenWindowsWontLockASessionThatSeemsLockedThePhoneIsNotToldItIsLocked()
    {
        _sessionLocked = true;
        _locker.Works = false;

        var answer = Gate().Request(Phone);

        Assert.False(answer.Locked);
        Assert.Equal(LockPcReason.Failed, answer.Reason);
    }

    [Fact]
    public void RefusalsDoNotStartTheFiveSecondWait()
    {
        var gate = Gate();
        _allowed = false;
        gate.Request(Phone);
        _allowed = true;

        Assert.True(gate.Request(Phone).Locked);
    }

    [Fact]
    public void WhenWindowsWontLockThePhoneIsTold()
    {
        _locker.Works = false;
        var gate = Gate();
        var raised = false;
        gate.Locked += _ => raised = true;

        var answer = gate.Request(Phone);

        Assert.False(answer.Locked);
        Assert.Equal(LockPcReason.Failed, answer.Reason);
        Assert.False(raised);
    }

    [Fact]
    public void TheSwitchIsOnByDefaultAndForOlderSettingsFiles()
    {
        Assert.True(new Background.AppSettings().LetPhonesLockPc);
        var path = Path.Combine(Path.GetTempPath(), "fs-lock-settings-" + Guid.NewGuid().ToString("N") + ".json");
        try
        {
            File.WriteAllText(path, """{"OnlyMyDevices":true}""");
            Assert.True(Background.AppSettings.Load(path).LetPhonesLockPc);
            File.WriteAllText(path, """{"LetPhonesLockPc":false}""");
            Assert.False(Background.AppSettings.Load(path).LetPhonesLockPc);
        }
        finally { File.Delete(path); }
    }

    [Fact]
    public void ManyRequestsAtOnceLockOnlyOnce()
    {
        var gate = Gate();
        Parallel.For(0, 32, _ => gate.Request(Phone));
        Assert.Equal(1, _locker.Calls);
    }
}
