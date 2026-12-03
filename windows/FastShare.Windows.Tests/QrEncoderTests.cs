using FastShare.Windows.Qr;

namespace FastShare.Windows.Tests;

public class QrEncoderTests
{
    [Fact]
    public void ErrorCorrectionWordsMatchTheTutorialsHelloWorld1M()
    {
        int[] data = [32, 91, 11, 120, 209, 114, 220, 77, 67, 64, 236, 17, 236, 17, 236, 17];
        Assert.Equal([196, 35, 39, 119, 235, 215, 231, 226, 93, 23], ReedSolomon.Encode(data, 10));
    }

    [Fact]
    public void FormatAndVersionInformationMatchTheTutorial()
    {
        Assert.Equal(0b110011000101111, QrSpec.FormatBits(QrLevel.L, 4));
        Assert.Equal(0b000111110010010100, QrSpec.VersionBits(7));
    }

    [Fact]
    public void HelloWorld1QMatchesTheTutorialsFinishedCode()
    {
        string[] expected =
        [
            "111111100001001111111", "100000101100101000001", "101110100101101011101", "101110101111101011101",
            "101110101101001011101", "100000100100101000001", "111111101010101111111", "000000001101100000000",
            "010111101100111011010", "101111010000111101110", "001010110001001100000", "101101000101100011000",
            "110111111110111011111", "000000001000100101000", "111111100110011001111", "100000101010010010111",
            "101110101101001000111", "101110101011100010100", "101110100100001000011", "100000101110011100110",
            "111111100101000000010",
        ];
        var code = QrEncoder.Encode("HELLO WORLD", QrLevel.Q, mask: 6);
        Assert.Equal(1, code.Version);
        Assert.Equal(expected, QrEncoder.ToRows(code.Modules));
    }

    [Fact]
    public void DrawsTheSameCodesAsThePhone()
    {
        var vectors = File.ReadAllLines(VectorsPath())
            .Where(line => line.Length > 0 && !line.StartsWith('#'))
            .ToList();
        Assert.True(vectors.Count >= 30);
        foreach (var line in vectors)
        {
            var parts = line.Split('\t');
            var text = Unescape(parts[0]);
            var level = Enum.Parse<QrLevel>(parts[1]);
            var code = QrEncoder.Encode(text, level);
            Assert.Equal(int.Parse(parts[2]), code.Version);
            Assert.Equal(int.Parse(parts[3]), code.Mask);
            Assert.Equal(parts[4].Split('/'), QrEncoder.ToRows(code.Modules));
        }
    }

    [Fact]
    public void PicksTheSmallestVersionThatFits()
    {
        Assert.Equal(9, QrEncoder.Encode(new string('a', 180)).Version);
        Assert.Equal(10, QrEncoder.Encode(new string('a', 181)).Version);
        Assert.Equal(40, QrEncoder.Encode(new string('a', 2331)).Version);
        Assert.Throws<ArgumentException>(() => QrEncoder.Encode(new string('a', 2332)));
    }

    [Fact]
    public void ImageHasTheQuietZoneAndEightPixelModules()
    {
        var code = QrEncoder.Encode("fastshare://turbo?v=2");
        var pixels = QrImage.Pixels(code, 8, out var width);
        Assert.Equal((code.Size + 8) * 8, width);
        Assert.Equal(255, pixels[0]); // quiet zone is white
        var corner = 4 * 8;
        Assert.Equal(0, pixels[corner * width + corner]); // finder corner is black
        Assert.Equal(0, pixels[(corner + 7) * width + corner + 7]);
        Assert.Equal(255, pixels[(corner + 8) * width + corner + 8]); // first ring of the finder is white
    }

    private static string VectorsPath()
    {
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir != null; dir = dir.Parent)
        {
            var candidate = Path.Combine(dir.FullName, "docs", "protocol", "qr-test-vectors.txt");
            if (File.Exists(candidate)) return candidate;
        }
        throw new FileNotFoundException("docs/protocol/qr-test-vectors.txt");
    }

    private static string Unescape(string s)
    {
        var output = new System.Text.StringBuilder();
        for (var i = 0; i < s.Length; i++)
        {
            if (s[i] == '\\' && i + 1 < s.Length)
            {
                output.Append(s[i + 1] switch { 't' => '\t', 'n' => '\n', var c => c });
                i++;
            }
            else output.Append(s[i]);
        }
        return output.ToString();
    }
}
