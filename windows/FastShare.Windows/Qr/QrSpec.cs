namespace FastShare.Windows.Qr;

/// <summary>Fixed facts of the QR code standard (ISO/IEC 18004), the same tables as the Android QrSpec.</summary>
internal static class QrSpec
{
    public const int ModeNumeric = 1;
    public const int ModeAlphanumeric = 2;
    public const int ModeByte = 4;
    public const string AlphanumericChars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";

    public static int Size(int version) => 17 + 4 * version;

    /// <summary>How the codewords of one version and level are split into Reed-Solomon blocks.</summary>
    public sealed class Blocks(int ecPerBlock, int group1, int data1, int group2, int data2)
    {
        public int EcPerBlock { get; } = ecPerBlock;
        public int Count { get; } = group1 + group2;
        public int DataCodewords { get; } = group1 * data1 + group2 * data2;
        public int TotalCodewords => DataCodewords + Count * EcPerBlock;
        public int MaxDataLength { get; } = group2 > 0 ? data2 : data1;
        public int DataLength(int block) => block < group1 ? data1 : data2;
    }

    // Per version 1..40, for L, M, Q, H: EC words per block, group 1 blocks, data words each, group 2 blocks, data words each.
    private static readonly int[] BlockTable =
    [
        7, 1, 19, 0, 0, 10, 1, 16, 0, 0, 13, 1, 13, 0, 0, 17, 1, 9, 0, 0, // 1
        10, 1, 34, 0, 0, 16, 1, 28, 0, 0, 22, 1, 22, 0, 0, 28, 1, 16, 0, 0, // 2
        15, 1, 55, 0, 0, 26, 1, 44, 0, 0, 18, 2, 17, 0, 0, 22, 2, 13, 0, 0, // 3
        20, 1, 80, 0, 0, 18, 2, 32, 0, 0, 26, 2, 24, 0, 0, 16, 4, 9, 0, 0, // 4
        26, 1, 108, 0, 0, 24, 2, 43, 0, 0, 18, 2, 15, 2, 16, 22, 2, 11, 2, 12, // 5
        18, 2, 68, 0, 0, 16, 4, 27, 0, 0, 24, 4, 19, 0, 0, 28, 4, 15, 0, 0, // 6
        20, 2, 78, 0, 0, 18, 4, 31, 0, 0, 18, 2, 14, 4, 15, 26, 4, 13, 1, 14, // 7
        24, 2, 97, 0, 0, 22, 2, 38, 2, 39, 22, 4, 18, 2, 19, 26, 4, 14, 2, 15, // 8
        30, 2, 116, 0, 0, 22, 3, 36, 2, 37, 20, 4, 16, 4, 17, 24, 4, 12, 4, 13, // 9
        18, 2, 68, 2, 69, 26, 4, 43, 1, 44, 24, 6, 19, 2, 20, 28, 6, 15, 2, 16, // 10
        20, 4, 81, 0, 0, 30, 1, 50, 4, 51, 28, 4, 22, 4, 23, 24, 3, 12, 8, 13, // 11
        24, 2, 92, 2, 93, 22, 6, 36, 2, 37, 26, 4, 20, 6, 21, 28, 7, 14, 4, 15, // 12
        26, 4, 107, 0, 0, 22, 8, 37, 1, 38, 24, 8, 20, 4, 21, 22, 12, 11, 4, 12, // 13
        30, 3, 115, 1, 116, 24, 4, 40, 5, 41, 20, 11, 16, 5, 17, 24, 11, 12, 5, 13, // 14
        22, 5, 87, 1, 88, 24, 5, 41, 5, 42, 30, 5, 24, 7, 25, 24, 11, 12, 7, 13, // 15
        24, 5, 98, 1, 99, 28, 7, 45, 3, 46, 24, 15, 19, 2, 20, 30, 3, 15, 13, 16, // 16
        28, 1, 107, 5, 108, 28, 10, 46, 1, 47, 28, 1, 22, 15, 23, 28, 2, 14, 17, 15, // 17
        30, 5, 120, 1, 121, 26, 9, 43, 4, 44, 28, 17, 22, 1, 23, 28, 2, 14, 19, 15, // 18
        28, 3, 113, 4, 114, 26, 3, 44, 11, 45, 26, 17, 21, 4, 22, 26, 9, 13, 16, 14, // 19
        28, 3, 107, 5, 108, 26, 3, 41, 13, 42, 30, 15, 24, 5, 25, 28, 15, 15, 10, 16, // 20
        28, 4, 116, 4, 117, 26, 17, 42, 0, 0, 28, 17, 22, 6, 23, 30, 19, 16, 6, 17, // 21
        28, 2, 111, 7, 112, 28, 17, 46, 0, 0, 30, 7, 24, 16, 25, 24, 34, 13, 0, 0, // 22
        30, 4, 121, 5, 122, 28, 4, 47, 14, 48, 30, 11, 24, 14, 25, 30, 16, 15, 14, 16, // 23
        30, 6, 117, 4, 118, 28, 6, 45, 14, 46, 30, 11, 24, 16, 25, 30, 30, 16, 2, 17, // 24
        26, 8, 106, 4, 107, 28, 8, 47, 13, 48, 30, 7, 24, 22, 25, 30, 22, 15, 13, 16, // 25
        28, 10, 114, 2, 115, 28, 19, 46, 4, 47, 28, 28, 22, 6, 23, 30, 33, 16, 4, 17, // 26
        30, 8, 122, 4, 123, 28, 22, 45, 3, 46, 30, 8, 23, 26, 24, 30, 12, 15, 28, 16, // 27
        30, 3, 117, 10, 118, 28, 3, 45, 23, 46, 30, 4, 24, 31, 25, 30, 11, 15, 31, 16, // 28
        30, 7, 116, 7, 117, 28, 21, 45, 7, 46, 30, 1, 23, 37, 24, 30, 19, 15, 26, 16, // 29
        30, 5, 115, 10, 116, 28, 19, 47, 10, 48, 30, 15, 24, 25, 25, 30, 23, 15, 25, 16, // 30
        30, 13, 115, 3, 116, 28, 2, 46, 29, 47, 30, 42, 24, 1, 25, 30, 23, 15, 28, 16, // 31
        30, 17, 115, 0, 0, 28, 10, 46, 23, 47, 30, 10, 24, 35, 25, 30, 19, 15, 35, 16, // 32
        30, 17, 115, 1, 116, 28, 14, 46, 21, 47, 30, 29, 24, 19, 25, 30, 11, 15, 46, 16, // 33
        30, 13, 115, 6, 116, 28, 14, 46, 23, 47, 30, 44, 24, 7, 25, 30, 59, 16, 1, 17, // 34
        30, 12, 121, 7, 122, 28, 12, 47, 26, 48, 30, 39, 24, 14, 25, 30, 22, 15, 41, 16, // 35
        30, 6, 121, 14, 122, 28, 6, 47, 34, 48, 30, 46, 24, 10, 25, 30, 2, 15, 64, 16, // 36
        30, 17, 122, 4, 123, 28, 29, 46, 14, 47, 30, 49, 24, 10, 25, 30, 24, 15, 46, 16, // 37
        30, 4, 122, 18, 123, 28, 13, 46, 32, 47, 30, 48, 24, 14, 25, 30, 42, 15, 32, 16, // 38
        30, 20, 117, 4, 118, 28, 40, 47, 7, 48, 30, 43, 24, 22, 25, 30, 10, 15, 67, 16, // 39
        30, 19, 118, 6, 119, 28, 18, 47, 31, 48, 30, 34, 24, 34, 25, 30, 20, 15, 61, 16, // 40
    ];

    private static readonly int[][] Alignment =
    [
        [], [6, 18], [6, 22], [6, 26], [6, 30], // 1-5
        [6, 34], [6, 22, 38], [6, 24, 42], [6, 26, 46], [6, 28, 50], // 6-10
        [6, 30, 54], [6, 32, 58], [6, 34, 62], [6, 26, 46, 66], // 11-14
        [6, 26, 48, 70], [6, 26, 50, 74], [6, 30, 54, 78], [6, 30, 56, 82], // 15-18
        [6, 30, 58, 86], [6, 34, 62, 90], [6, 28, 50, 72, 94], // 19-21
        [6, 26, 50, 74, 98], [6, 30, 54, 78, 102], [6, 28, 54, 80, 106], // 22-24
        [6, 32, 58, 84, 110], [6, 30, 58, 86, 114], [6, 34, 62, 90, 118], // 25-27
        [6, 26, 50, 74, 98, 122], [6, 30, 54, 78, 102, 126], [6, 26, 52, 78, 104, 130], // 28-30
        [6, 30, 56, 82, 108, 134], [6, 34, 60, 86, 112, 138], [6, 30, 58, 86, 114, 142], // 31-33
        [6, 34, 62, 90, 118, 146], [6, 30, 54, 78, 102, 126, 150], // 34-35
        [6, 24, 50, 76, 102, 128, 154], [6, 28, 54, 80, 106, 132, 158], // 36-37
        [6, 32, 58, 84, 110, 136, 162], [6, 26, 54, 82, 110, 138, 166], // 38-39
        [6, 30, 58, 86, 114, 142, 170], // 40
    ];

    private static int LevelIndex(QrLevel level) => (int)level; // L, M, Q, H in table order

    private static int LevelBits(QrLevel level) => level switch
    {
        QrLevel.L => 1,
        QrLevel.M => 0,
        QrLevel.Q => 3,
        _ => 2,
    };

    public static Blocks GetBlocks(int version, QrLevel level)
    {
        var at = ((version - 1) * 4 + LevelIndex(level)) * 5;
        var t = BlockTable;
        return new Blocks(t[at], t[at + 1], t[at + 2], t[at + 3], t[at + 4]);
    }

    public static int[] AlignmentCenters(int version) => Alignment[version - 1];

    public static bool HasAlignmentAt(int[] centers, int cx, int cy)
    {
        int first = centers[0], last = centers[^1];
        return !((cx == first && cy == first) || (cx == last && cy == first) || (cx == first && cy == last));
    }

    /// <summary>The 15-bit format information: level and mask, BCH(15,5) check bits, then the fixed XOR mask.</summary>
    public static int FormatBits(QrLevel level, int mask)
    {
        var data = (LevelBits(level) << 3) | mask;
        return ((data << 10) | BchRemainder(data << 10, 0x537)) ^ 0x5412;
    }

    /// <summary>The 18-bit version information (versions 7 and up): version then 12 Golay check bits.</summary>
    public static int VersionBits(int version) => (version << 12) | BchRemainder(version << 12, 0x1F25);

    private static int HighestBit(int value) => 31 - System.Numerics.BitOperations.LeadingZeroCount((uint)value);

    private static int BchRemainder(int value, int generator)
    {
        var degree = HighestBit(generator);
        var rest = value;
        while (rest != 0 && HighestBit(rest) >= degree) rest ^= generator << (HighestBit(rest) - degree);
        return rest;
    }

    /// <summary>Copy 1 of format bit index (0 = most significant), next to the top-left finder: (x, y).</summary>
    public static (int X, int Y) FormatPosition1(int index) => index switch
    {
        <= 5 => (index, 8),
        6 => (7, 8),
        7 => (8, 8),
        8 => (8, 7),
        _ => (8, 14 - index),
    };

    /// <summary>Copy 2: up the left of the bottom-left finder, then under the top-right one.</summary>
    public static (int X, int Y) FormatPosition2(int index, int size) =>
        index <= 6 ? (8, size - 1 - index) : (size - 15 + index, 8);

    public static (int X, int Y) VersionPositionBottomLeft(int bit, int size) => (bit / 3, size - 11 + bit % 3);

    public static (int X, int Y) VersionPositionTopRight(int bit, int size) => (size - 11 + bit % 3, bit / 3);

    public static bool Masked(int mask, int x, int y) => mask switch
    {
        0 => (y + x) % 2 == 0,
        1 => y % 2 == 0,
        2 => x % 3 == 0,
        3 => (y + x) % 3 == 0,
        4 => (y / 2 + x / 3) % 2 == 0,
        5 => (y * x) % 2 + (y * x) % 3 == 0,
        6 => ((y * x) % 2 + (y * x) % 3) % 2 == 0,
        7 => ((y + x) % 2 + (y * x) % 3) % 2 == 0,
        _ => throw new ArgumentOutOfRangeException(nameof(mask)),
    };

    public static int CountBits(int mode, int version)
    {
        var band = version <= 9 ? 0 : version <= 26 ? 1 : 2;
        return mode switch
        {
            ModeNumeric => new[] { 10, 12, 14 }[band],
            ModeAlphanumeric => new[] { 9, 11, 13 }[band],
            ModeByte => new[] { 8, 16, 16 }[band],
            _ => throw new ArgumentOutOfRangeException(nameof(mode)),
        };
    }

    private static readonly int[]?[] DataOrders = new int[41][];

    /// <summary>
    /// Every data module as y * size + x, in placement order: two-module-wide columns from the right edge,
    /// going up then down in turn, right module before left, skipping the vertical timing column.
    /// </summary>
    public static int[] DataOrder(int version)
    {
        lock (DataOrders)
        {
            return DataOrders[version] ??= BuildDataOrder(version);
        }
    }

    private static int[] BuildDataOrder(int version)
    {
        var size = Size(version);
        var area = FunctionArea(version);
        var order = new List<int>(size * size);
        var upward = true;
        for (var right = size - 1; right > 0; right -= 2)
        {
            if (right == 6) right--; // the vertical timing pattern
            for (var step = 0; step < size; step++)
            {
                var y = upward ? size - 1 - step : step;
                foreach (var x in new[] { right, right - 1 })
                    if (!area[y, x]) order.Add(y * size + x);
            }
            upward = !upward;
        }
        return [.. order];
    }

    /// <summary>Modules that are not data: finders, separators, timing, alignment, format and version areas ([y, x]).</summary>
    private static bool[,] FunctionArea(int version)
    {
        var size = Size(version);
        var area = new bool[size, size];
        void Fill(int x0, int y0, int w, int h)
        {
            for (var y = y0; y < y0 + h; y++)
                for (var x = x0; x < x0 + w; x++)
                    area[y, x] = true;
        }
        Fill(0, 0, 9, 9);
        Fill(size - 8, 0, 8, 9);
        Fill(0, size - 8, 9, 8);
        Fill(6, 0, 1, size);
        Fill(0, 6, size, 1);
        var centers = AlignmentCenters(version);
        foreach (var cy in centers)
            foreach (var cx in centers)
                if (HasAlignmentAt(centers, cx, cy)) Fill(cx - 2, cy - 2, 5, 5);
        if (version >= 7)
        {
            Fill(0, size - 11, 6, 3);
            Fill(size - 11, 0, 3, 6);
        }
        return area;
    }
}
