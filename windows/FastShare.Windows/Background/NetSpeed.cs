namespace FastShare.Windows.Background;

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
