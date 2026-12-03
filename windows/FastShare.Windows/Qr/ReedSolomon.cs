namespace FastShare.Windows.Qr;

/// <summary>
/// Reed-Solomon error correction words over GF(2^8) with the QR field polynomial 0x11D and the generator
/// whose roots are 2^0 .. 2^(ecLen-1). The PC only draws codes, so only encoding is here.
/// </summary>
internal static class ReedSolomon
{
    private static readonly int[] Exp = new int[512];
    private static readonly int[] Log = new int[256];
    private static readonly Dictionary<int, int[]> Generators = [];

    static ReedSolomon()
    {
        var value = 1;
        for (var power = 0; power < 255; power++)
        {
            Exp[power] = value;
            Log[value] = power;
            value <<= 1;
            if ((value & 0x100) != 0) value ^= 0x11D;
        }
        for (var power = 255; power < 512; power++) Exp[power] = Exp[power - 255];
    }

    public static int Multiply(int a, int b) => a == 0 || b == 0 ? 0 : Exp[Log[a] + Log[b]];

    public static int Power(int power) => Exp[((power % 255) + 255) % 255];

    /// <summary>Generator polynomial of degree ecLen, highest power first (leading 1 included).</summary>
    public static int[] Generator(int ecLen)
    {
        lock (Generators)
        {
            if (Generators.TryGetValue(ecLen, out var known)) return known;
            var poly = new[] { 1 };
            for (var i = 0; i < ecLen; i++)
            {
                var next = new int[poly.Length + 1];
                var root = Power(i);
                for (var j = 0; j < poly.Length; j++)
                {
                    next[j] ^= poly[j];
                    next[j + 1] ^= Multiply(poly[j], root);
                }
                poly = next;
            }
            Generators[ecLen] = poly;
            return poly;
        }
    }

    /// <summary>The ecLen error correction words for the data (each 0..255).</summary>
    public static int[] Encode(int[] data, int ecLen)
    {
        var gen = Generator(ecLen);
        var rest = new int[ecLen];
        foreach (var word in data)
        {
            var factor = word ^ rest[0];
            Array.Copy(rest, 1, rest, 0, ecLen - 1);
            rest[ecLen - 1] = 0;
            if (factor == 0) continue;
            for (var i = 0; i < ecLen; i++) rest[i] ^= Multiply(gen[i + 1], factor);
        }
        return rest;
    }
}
