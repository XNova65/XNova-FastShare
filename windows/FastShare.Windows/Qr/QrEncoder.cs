using System.Text;

namespace FastShare.Windows.Qr;

/// <summary>Error correction level: about 7%, 15%, 25% or 30% of the codewords can be restored.</summary>
public enum QrLevel { L, M, Q, H }

/// <summary>A finished QR symbol: Modules[y, x] is true for dark, without the quiet zone.</summary>
public sealed record QrCode(int Version, QrLevel Level, int Mask, bool[,] Modules)
{
    public int Size => Modules.GetLength(0);
}

/// <summary>
/// FastShare's own QR code maker, written from the public description of ISO/IEC 18004.
/// It draws exactly what the Android QrEncoder draws (shared test vectors in docs/protocol/qr-test-vectors.txt):
/// numeric mode for digits only, alphanumeric for the 45-character set, otherwise UTF-8 bytes;
/// the smallest version that fits; the mask with the lowest standard penalty.
/// </summary>
public static class QrEncoder
{
    public static QrCode Encode(string text, QrLevel level = QrLevel.M, int minVersion = 1, int maxVersion = 40, int mask = -1)
    {
        if (mask is < -1 or > 7) throw new ArgumentOutOfRangeException(nameof(mask));
        var segment = Segment.Of(text);
        var version = -1;
        for (var v = minVersion; v <= maxVersion; v++)
        {
            if (segment.BitLength(v) <= QrSpec.GetBlocks(v, level).DataCodewords * 8) { version = v; break; }
        }
        if (version < 0) throw new ArgumentException($"Text of {text.Length} characters does not fit a version {maxVersion}-{level} code");

        var message = FinalMessage(DataCodewords(segment, version, level), version, level);
        var basis = BaseMatrix(version);
        PlaceMessage(basis, message, version);

        bool[,]? best = null;
        var bestMask = -1;
        var bestPenalty = int.MaxValue;
        var masks = mask >= 0 ? new[] { mask } : Enumerable.Range(0, 8).ToArray();
        foreach (var candidate in masks)
        {
            var matrix = (bool[,])basis.Clone();
            ApplyMask(matrix, version, candidate);
            DrawFormat(matrix, level, candidate);
            var score = masks.Length == 1 ? 0 : Penalty(matrix);
            if (score < bestPenalty) { best = matrix; bestMask = candidate; bestPenalty = score; }
        }
        return new QrCode(version, level, bestMask, best!);
    }

    // ---- Data ----

    private sealed class Segment(int mode, int count, Action<BitBuffer> writeData)
    {
        private readonly int _dataBits = Measure(writeData);

        private static int Measure(Action<BitBuffer> write) { var b = new BitBuffer(); write(b); return b.Size; }

        public int BitLength(int version) => 4 + QrSpec.CountBits(mode, version) + _dataBits;

        public void Write(BitBuffer buffer, int version)
        {
            buffer.Append(mode, 4);
            buffer.Append(count, QrSpec.CountBits(mode, version));
            writeData(buffer);
        }

        public static Segment Of(string text)
        {
            if (text.Length > 0 && text.All(c => c is >= '0' and <= '9'))
            {
                return new Segment(QrSpec.ModeNumeric, text.Length, b =>
                {
                    for (var i = 0; i < text.Length; i += 3)
                    {
                        var chunk = text.Substring(i, Math.Min(3, text.Length - i));
                        b.Append(int.Parse(chunk), chunk.Length * 3 + 1);
                    }
                });
            }
            if (text.Length > 0 && text.All(c => QrSpec.AlphanumericChars.Contains(c)))
            {
                return new Segment(QrSpec.ModeAlphanumeric, text.Length, b =>
                {
                    var i = 0;
                    for (; i + 1 < text.Length; i += 2)
                        b.Append(QrSpec.AlphanumericChars.IndexOf(text[i]) * 45 + QrSpec.AlphanumericChars.IndexOf(text[i + 1]), 11);
                    if (i < text.Length) b.Append(QrSpec.AlphanumericChars.IndexOf(text[i]), 6);
                });
            }
            var bytes = Encoding.UTF8.GetBytes(text);
            return new Segment(QrSpec.ModeByte, bytes.Length, b => { foreach (var x in bytes) b.Append(x, 8); });
        }
    }

    private static int[] DataCodewords(Segment segment, int version, QrLevel level)
    {
        var capacity = QrSpec.GetBlocks(version, level).DataCodewords * 8;
        var buffer = new BitBuffer();
        segment.Write(buffer, version);
        buffer.Append(0, Math.Min(4, capacity - buffer.Size)); // terminator
        if (buffer.Size % 8 != 0) buffer.Append(0, 8 - buffer.Size % 8);
        for (var pad = 0; buffer.Size < capacity; pad++) buffer.Append(pad % 2 == 0 ? 0xEC : 0x11, 8);
        return buffer.ToBytes();
    }

    /// <summary>Splits the data into blocks, adds each block's error correction words and interleaves them.</summary>
    internal static int[] FinalMessage(int[] data, int version, QrLevel level)
    {
        var blocks = QrSpec.GetBlocks(version, level);
        var dataBlocks = new List<int[]>();
        var offset = 0;
        for (var b = 0; b < blocks.Count; b++)
        {
            var length = blocks.DataLength(b);
            dataBlocks.Add(data[offset..(offset + length)]);
            offset += length;
        }
        var ecBlocks = dataBlocks.Select(d => ReedSolomon.Encode(d, blocks.EcPerBlock)).ToList();
        var output = new int[blocks.TotalCodewords];
        var at = 0;
        for (var i = 0; i < blocks.MaxDataLength; i++)
            foreach (var block in dataBlocks) if (i < block.Length) output[at++] = block[i];
        for (var i = 0; i < blocks.EcPerBlock; i++)
            foreach (var block in ecBlocks) output[at++] = block[i];
        return output;
    }

    // ---- Matrix (indexed [y, x]) ----

    private static bool[,] BaseMatrix(int version)
    {
        var size = QrSpec.Size(version);
        var m = new bool[size, size];
        foreach (var (fx, fy) in new[] { (0, 0), (size - 7, 0), (0, size - 7) })
        {
            for (var dy = 0; dy < 7; dy++)
                for (var dx = 0; dx < 7; dx++)
                    m[fy + dy, fx + dx] = Math.Max(Math.Abs(dx - 3), Math.Abs(dy - 3)) != 2;
        }
        for (var i = 8; i < size - 8; i++)
        {
            m[6, i] = i % 2 == 0;
            m[i, 6] = i % 2 == 0;
        }
        var centers = QrSpec.AlignmentCenters(version);
        foreach (var cy in centers)
            foreach (var cx in centers)
            {
                if (!QrSpec.HasAlignmentAt(centers, cx, cy)) continue;
                for (var dy = -2; dy <= 2; dy++)
                    for (var dx = -2; dx <= 2; dx++)
                        m[cy + dy, cx + dx] = Math.Max(Math.Abs(dx), Math.Abs(dy)) != 1;
            }
        m[size - 8, 8] = true; // dark module
        if (version >= 7)
        {
            var bits = QrSpec.VersionBits(version);
            for (var bit = 0; bit < 18; bit++)
            {
                var dark = ((bits >> bit) & 1) == 1;
                var (x1, y1) = QrSpec.VersionPositionBottomLeft(bit, size);
                var (x2, y2) = QrSpec.VersionPositionTopRight(bit, size);
                m[y1, x1] = dark;
                m[y2, x2] = dark;
            }
        }
        return m;
    }

    private static void PlaceMessage(bool[,] m, int[] message, int version)
    {
        var order = QrSpec.DataOrder(version);
        var size = m.GetLength(0);
        for (var i = 0; i < message.Length * 8; i++)
        {
            var dark = ((message[i >> 3] >> (7 - (i & 7))) & 1) == 1;
            m[order[i] / size, order[i] % size] = dark;
        }
    }

    private static void ApplyMask(bool[,] m, int version, int mask)
    {
        var size = m.GetLength(0);
        foreach (var p in QrSpec.DataOrder(version))
        {
            int x = p % size, y = p / size;
            if (QrSpec.Masked(mask, x, y)) m[y, x] = !m[y, x];
        }
    }

    private static void DrawFormat(bool[,] m, QrLevel level, int mask)
    {
        var size = m.GetLength(0);
        var bits = QrSpec.FormatBits(level, mask);
        for (var index = 0; index < 15; index++)
        {
            var dark = ((bits >> (14 - index)) & 1) == 1;
            var (x1, y1) = QrSpec.FormatPosition1(index);
            var (x2, y2) = QrSpec.FormatPosition2(index, size);
            m[y1, x1] = dark;
            m[y2, x2] = dark;
        }
    }

    private static readonly bool[] FinderLightAfter = [true, false, true, true, true, false, true, false, false, false, false];
    private static readonly bool[] FinderLightBefore = [false, false, false, false, true, false, true, true, true, false, true];

    /// <summary>The standard's four penalty rules, scored exactly as the Android encoder does.</summary>
    internal static int Penalty(bool[,] m)
    {
        var n = m.GetLength(0);
        var score = 0;
        foreach (var horizontal in new[] { true, false })
        {
            for (var line = 0; line < n; line++)
            {
                bool At(int i) => horizontal ? m[line, i] : m[i, line];
                var run = 1;
                for (var i = 1; i <= n; i++)
                {
                    if (i < n && At(i) == At(i - 1)) run++;
                    else
                    {
                        if (run >= 5) score += 3 + (run - 5);
                        run = 1;
                    }
                }
                for (var i = 0; i <= n - 11; i++)
                {
                    if (Matches(i, FinderLightAfter, At) || Matches(i, FinderLightBefore, At)) score += 40;
                }
            }
        }
        var dark = 0;
        for (var y = 0; y < n; y++)
            for (var x = 0; x < n; x++)
            {
                if (m[y, x]) dark++;
                if (x < n - 1 && y < n - 1)
                {
                    var c = m[y, x];
                    if (m[y, x + 1] == c && m[y + 1, x] == c && m[y + 1, x + 1] == c) score += 3;
                }
            }
        var total = n * n;
        var distance = Math.Abs(dark * 100 - 50 * total);
        score += distance / (5 * total) * 10;
        return score;
    }

    private static bool Matches(int start, bool[] pattern, Func<int, bool> at)
    {
        for (var k = 0; k < pattern.Length; k++) if (at(start + k) != pattern[k]) return false;
        return true;
    }

    /// <summary>Rows of '1' (dark) and '0' (light), as the shared test vectors write them.</summary>
    public static IReadOnlyList<string> ToRows(bool[,] modules)
    {
        var size = modules.GetLength(0);
        var rows = new string[size];
        for (var y = 0; y < size; y++)
        {
            var row = new StringBuilder(size);
            for (var x = 0; x < size; x++) row.Append(modules[y, x] ? '1' : '0');
            rows[y] = row.ToString();
        }
        return rows;
    }

    private sealed class BitBuffer
    {
        private readonly List<bool> _bits = [];
        public int Size => _bits.Count;

        public void Append(int value, int count)
        {
            for (var i = count - 1; i >= 0; i--) _bits.Add(((value >> i) & 1) == 1);
        }

        public int[] ToBytes()
        {
            var bytes = new int[_bits.Count / 8];
            for (var i = 0; i < bytes.Length; i++)
                for (var b = 0; b < 8; b++)
                    bytes[i] = (bytes[i] << 1) | (_bits[i * 8 + b] ? 1 : 0);
            return bytes;
        }
    }
}
