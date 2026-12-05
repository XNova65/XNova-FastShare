using System.Net.NetworkInformation;

namespace FastShare.Windows.Background;

/// <summary>
/// One network adapter's byte counters at one moment. [HasAddress]: it has an IP address of its own. The filter layers
/// Windows stacks on an adapter (QoS, WFP, VirtualBox...) are listed as interfaces too, with the same counters and no address.
/// </summary>
public readonly record struct AdapterReading(string Id, OperationalStatus Status, NetworkInterfaceType Type, long Sent, long Received, bool HasAddress = true);

/// <summary>Pure helpers for the network speed meter on the taskbar.</summary>
public static class NetSpeed
{
    private static readonly string[] Units = ["B/s", "KB/s", "MB/s", "GB/s"];

    /// <summary>Bytes per second between two counter readings. A counter that reset or went backwards, or no time, is 0.</summary>
    public static double Rate(long previousBytes, long currentBytes, double seconds)
    {
        if (seconds <= 0 || currentBytes < previousBytes) return 0;
        return (currentBytes - previousBytes) / seconds;
    }

    /// <summary>
    /// The counters of the adapters that count: up, not loopback or a tunnel, and with an IP address (so each adapter's
    /// traffic is counted once, not again for every filter layer on it). Keyed by adapter id.
    /// </summary>
    public static Dictionary<string, (long Sent, long Received)> Counted(IEnumerable<AdapterReading> readings)
    {
        var counted = new Dictionary<string, (long Sent, long Received)>();
        foreach (var reading in readings)
            if (reading.HasAddress && IsCounted(reading.Status, reading.Type)) counted[reading.Id] = (reading.Sent, reading.Received);
        return counted;
    }

    public static bool IsCounted(OperationalStatus status, NetworkInterfaceType type) =>
        status == OperationalStatus.Up && type is not (NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel);

    /// <summary>
    /// Total upload and download in bytes per second. Each adapter is compared with itself, so one that appeared or went
    /// away between the two readings adds nothing, and one whose counter reset only zeroes its own share.
    /// </summary>
    public static (double Up, double Down) Speeds(
        IReadOnlyDictionary<string, (long Sent, long Received)> previous,
        IReadOnlyDictionary<string, (long Sent, long Received)> current, double seconds)
    {
        double up = 0, down = 0;
        foreach (var (id, now) in current)
        {
            if (!previous.TryGetValue(id, out var before)) continue;
            up += Rate(before.Sent, now.Sent, seconds);
            down += Rate(before.Received, now.Received, seconds);
        }
        return (up, down);
    }

    /// <summary>"0 B/s", "512 B/s", "9.72 KB/s", "19.2 KB/s", "1.25 MB/s": decimal units, three significant digits.</summary>
    public static string Format(double bytesPerSecond)
    {
        var value = double.IsNaN(bytesPerSecond) || bytesPerSecond < 0 ? 0 : bytesPerSecond;
        for (var unit = 0; ; unit++)
        {
            var scaled = value / Math.Pow(1000, unit);
            var rounded = unit == 0 ? Math.Round(scaled, MidpointRounding.AwayFromZero) : Round(scaled);
            // Rounding can reach 1000 (999.6 B/s): the next unit takes over, so it never reads "1000 KB/s".
            if (rounded < 1000 || unit == Units.Length - 1)
                return $"{rounded.ToString(unit == 0 ? "0" : Digits(rounded), System.Globalization.CultureInfo.InvariantCulture)} {Units[unit]}";
        }
    }

    private static double Round(double scaled) => Math.Round(scaled, scaled < 9.995 ? 2 : scaled < 99.95 ? 1 : 0, MidpointRounding.AwayFromZero);

    private static string Digits(double rounded) => rounded < 10 ? "0.00" : rounded < 100 ? "0.0" : "0";
}
