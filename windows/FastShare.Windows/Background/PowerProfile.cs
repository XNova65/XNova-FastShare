using System.Diagnostics;
using System.Runtime;
using System.Runtime.InteropServices;

namespace FastShare.Windows.Background;

/// <summary>
/// Runs the idle app in Windows' efficiency mode and returns unused memory. Work such as a transfer
/// or an open window holds a <see cref="Busy"/> token, which restores full speed at once.
/// </summary>
public static class PowerProfile
{
    private const int ProcessPowerThrottling = 4;
    private const uint ExecutionSpeed = 1;
    private static int _busy;
    private static int _generation;

    public static IDisposable Busy()
    {
        Interlocked.Increment(ref _generation);
        if (Interlocked.Increment(ref _busy) == 1) SetEfficient(false);
        return new Token();
    }

    /// <summary>Call once at startup, after the app has settled.</summary>
    public static void EnterIdle()
    {
        if (Volatile.Read(ref _busy) != 0) return;
        SetEfficient(true);
        TrimMemory();
    }

    private static void Release()
    {
        if (Interlocked.Decrement(ref _busy) != 0) return;
        var generation = Interlocked.Increment(ref _generation);
        // A short delay, so several files in a row don't flip the mode each time.
        _ = Task.Delay(TimeSpan.FromSeconds(5)).ContinueWith(_ =>
        {
            if (generation == Volatile.Read(ref _generation)) EnterIdle();
        }, TaskScheduler.Default);
    }

    private static void TrimMemory()
    {
        GCSettings.LargeObjectHeapCompactionMode = GCLargeObjectHeapCompactionMode.CompactOnce;
        GC.Collect(GC.MaxGeneration, GCCollectionMode.Aggressive, blocking: true, compacting: true);
        GC.WaitForPendingFinalizers();
        try
        {
            using var process = Process.GetCurrentProcess();
            EmptyWorkingSet(process.Handle);
        }
        catch (Exception error) when (error is DllNotFoundException or EntryPointNotFoundException) { }
    }

    private static void SetEfficient(bool efficient)
    {
        try
        {
            using var process = Process.GetCurrentProcess();
            process.PriorityClass = efficient ? ProcessPriorityClass.Idle : ProcessPriorityClass.Normal;
            var state = new PowerThrottlingState { Version = 1, ControlMask = ExecutionSpeed, StateMask = efficient ? ExecutionSpeed : 0 };
            SetProcessInformation(process.Handle, ProcessPowerThrottling, ref state, (uint)Marshal.SizeOf<PowerThrottlingState>());
        }
        catch (Exception error) when (error is InvalidOperationException or System.ComponentModel.Win32Exception or EntryPointNotFoundException) { }
    }

    private sealed class Token : IDisposable
    {
        private int _released;
        public void Dispose()
        {
            if (Interlocked.Exchange(ref _released, 1) == 0) Release();
        }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct PowerThrottlingState
    {
        public uint Version;
        public uint ControlMask;
        public uint StateMask;
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool SetProcessInformation(IntPtr process, int informationClass, ref PowerThrottlingState information, uint size);

    [DllImport("psapi.dll", SetLastError = true)]
    private static extern bool EmptyWorkingSet(IntPtr process);
}
