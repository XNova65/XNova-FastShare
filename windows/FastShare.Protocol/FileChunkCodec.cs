using System.Buffers.Binary;
using System.IO;

namespace FastShare.Protocol;

/// <summary>Frames bounded raw-file chunks so a stream can end or cancel cleanly.</summary>
public static class FileChunkCodec
{
    public const int MaxChunkBytes = 1024 * 1024;

    public static async Task WriteAsync(Stream output, ReadOnlyMemory<byte> chunk, CancellationToken cancellationToken)
    {
        if (chunk.Length is < 1 or > MaxChunkBytes)
            throw new ArgumentException("Invalid file chunk length", nameof(chunk));
        var header = new byte[sizeof(uint)];
        BinaryPrimitives.WriteUInt32BigEndian(header, checked((uint)chunk.Length));
        await output.WriteAsync(header, cancellationToken).ConfigureAwait(false);
        await output.WriteAsync(chunk, cancellationToken).ConfigureAwait(false);
    }

    public static async Task WriteTerminatorAsync(Stream output, CancellationToken cancellationToken)
    {
        var header = new byte[sizeof(uint)];
        await output.WriteAsync(header, cancellationToken).ConfigureAwait(false);
    }

    public static async Task<byte[]> ReadAsync(Stream input, CancellationToken cancellationToken)
    {
        var chunk = new byte[MaxChunkBytes];
        var length = await ReadIntoAsync(input, chunk, cancellationToken).ConfigureAwait(false);
        return chunk.AsSpan(0, length).ToArray();
    }

    public static async Task<int> ReadIntoAsync(Stream input, Memory<byte> destination, CancellationToken cancellationToken)
    {
        var header = new byte[sizeof(uint)];
        await ReadExactlyAsync(input, header, cancellationToken).ConfigureAwait(false);
        var length = BinaryPrimitives.ReadUInt32BigEndian(header);
        if (length == 0) return 0;
        if (length > MaxChunkBytes || length > destination.Length)
            throw new ArgumentException("Invalid file chunk length", nameof(input));

        var chunkLength = checked((int)length);
        await ReadExactlyAsync(input, destination[..chunkLength], cancellationToken).ConfigureAwait(false);
        return chunkLength;
    }

    private static async Task ReadExactlyAsync(Stream input, Memory<byte> buffer, CancellationToken cancellationToken)
    {
        var offset = 0;
        while (offset < buffer.Length)
        {
            var read = await input.ReadAsync(buffer[offset..], cancellationToken).ConfigureAwait(false);
            if (read == 0) throw new EndOfStreamException("Peer closed during a file chunk");
            offset += read;
        }
    }
}
