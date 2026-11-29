using System.Buffers.Binary;
using System.Text;

namespace FastShare.Protocol.Tests;

public class ProtocolCodecTests
{
    [Fact]
    public void ReadsAPhonesQuestionBeforeADirectLink()
    {
        var json = System.Text.Encoding.UTF8.GetBytes(
            """{"type":"linkAsk","sessionId":"0123456789abcdef0123456789abcdef","senderName":"Redmi 9 Power","files":[{"type":"file","fileId":"11111111111111111111111111111111","displayName":"VID.mp4","mimeType":"video/mp4","sizeBytes":340217693}]}""");
        var ask = ProtocolMessageCodec.Deserialize<LinkAskMessage>(json);
        Assert.Equal("Redmi 9 Power", ask.SenderName);
        var file = Assert.Single(ask.Files);
        Assert.Equal(("VID.mp4", "video/mp4", 340217693L), (file.DisplayName, file.MimeType, file.SizeBytes));
        var answer = System.Text.Encoding.UTF8.GetString(ProtocolMessageCodec.Serialize(new LinkAnswerMessage("linkAnswer", ask.SessionId, "accepted")));
        Assert.Contains("\"type\":\"linkAnswer\"", answer);
        Assert.Contains("\"answer\":\"accepted\"", answer);
    }

    [Fact]
    public void IgnoresOptionalFieldsThatNewerPhonesAdd()
    {
        // A phone receiving may offer extra data connections; this app doesn't use them and must not mind them.
        var payload = """{"type":"resume","sessionId":"s1","streams":4,"streamToken":"ab12","files":[{"type":"offset","fileId":"f1","offsetBytes":7}]}"""u8.ToArray();

        var resume = ProtocolMessageCodec.Deserialize<ResumeMessage>(payload);

        Assert.Equal("s1", resume.SessionId);
        Assert.Equal(7, Assert.Single(resume.Files).OffsetBytes);
    }

    [Fact]
    public void EncodesBigEndianLengthAndRoundTripsJsonPayload()
    {
        var codec = typeof(ProtocolFrameCodec);
        var payload = "{\"type\":\"hello\",\"protocolVersion\":1}"u8.ToArray();

        var frame = ProtocolFrameCodec.Encode(payload);

        Assert.Equal(payload.Length, BinaryPrimitives.ReadInt32BigEndian(frame.AsSpan(0, 4)));
        Assert.Equal(payload, frame.AsSpan(4).ToArray());
        Assert.Equal(payload, ProtocolFrameCodec.Decode(frame));
    }

    [Fact]
    public void RejectsFramesLargerThanOneMiB()
    {
        var error = Assert.Throws<ArgumentException>(() => ProtocolFrameCodec.Encode(new byte[1_048_577]));

        Assert.NotNull(error.Message);
    }

    [Fact]
    public void RejectsTruncatedFrameBody()
    {
        var error = Assert.Throws<ArgumentException>(() =>
            ProtocolFrameCodec.Decode(new byte[] { 0, 0, 0, 2, 0x7B }));

        Assert.NotNull(error.Message);
    }

    [Fact]
    public void JsonCodecPreservesInt64ValuesAndCamelCasePropertyNames()
    {
        const string json = "{\"type\":\"offer\",\"protocolVersion\":1,\"files\":[{\"fileId\":\"f1\",\"displayName\":\"movie.bin\",\"mimeType\":\"application/octet-stream\",\"sizeBytes\":9007199254740993}]}";

        var bytes = ProtocolMessageCodec.Encode(json);
        var result = ProtocolMessageCodec.Decode(bytes);

        Assert.Equal(json, result);
    }

    [Theory]
    [InlineData("not-json")]
    [InlineData("[1,2,3]")]
    public void JsonCodecRejectsMalformedOrNonObjectPayloads(string invalid)
    {
        var error = Assert.Throws<ArgumentException>(() => ProtocolMessageCodec.Encode(invalid));

        Assert.NotNull(error.Message);
    }

    [Fact]
    public async Task FileChunkCodecFramesBoundedChunksAndZeroLengthTerminator()
    {
        var stream = new MemoryStream();
        var content = new byte[] { 1, 2, 3, 4 };

        await FileChunkCodec.WriteAsync(stream, content, CancellationToken.None);
        await FileChunkCodec.WriteTerminatorAsync(stream, CancellationToken.None);
        stream.Position = 0;

        Assert.Equal(content, await FileChunkCodec.ReadAsync(stream, CancellationToken.None));
        Assert.Empty(await FileChunkCodec.ReadAsync(stream, CancellationToken.None));
    }

    [Fact]
    public async Task FileChunkCodecReadsPartialHeadersAndPayloadsExactly()
    {
        var stream = new LimitedReadStream(new MemoryStream(new byte[] { 0, 0, 0, 3, 7, 8, 9 }), 2);

        Assert.Equal(new byte[] { 7, 8, 9 }, await FileChunkCodec.ReadAsync(stream, CancellationToken.None));
    }

    [Fact]
    public async Task FileChunkCodecWritesUsedBufferRangeAndReadsIntoReusableBuffer()
    {
        using var stream = new MemoryStream();
        var source = new byte[] { 1, 2, 3, 99, 99 };

        await FileChunkCodec.WriteAsync(stream, source.AsMemory(0, 3), CancellationToken.None);
        await FileChunkCodec.WriteTerminatorAsync(stream, CancellationToken.None);
        stream.Position = 0;
        var destination = new byte[5];
        var read = await FileChunkCodec.ReadIntoAsync(stream, destination, CancellationToken.None);

        Assert.Equal(3, read);
        Assert.Equal(new byte[] { 1, 2, 3 }, destination[..read]);
        Assert.Equal(0, await FileChunkCodec.ReadIntoAsync(stream, destination, CancellationToken.None));
    }

    [Fact]
    public async Task FileChunkCodecRejectsOversizedChunks()
    {
        await Assert.ThrowsAsync<ArgumentException>(() =>
            FileChunkCodec.WriteAsync(new MemoryStream(), new byte[1_048_577], CancellationToken.None));
    }

    private sealed class LimitedReadStream(Stream inner, int limit) : Stream
    {
        public override bool CanRead => inner.CanRead;
        public override bool CanSeek => false;
        public override bool CanWrite => false;
        public override long Length => throw new NotSupportedException();
        public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
        public override int Read(byte[] buffer, int offset, int count) => inner.Read(buffer, offset, Math.Min(count, limit));
        public override ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken cancellationToken = default) =>
            inner.ReadAsync(buffer[..Math.Min(buffer.Length, limit)], cancellationToken);
        public override void Flush() => throw new NotSupportedException();
        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
        public override void SetLength(long value) => throw new NotSupportedException();
        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
    }
}
