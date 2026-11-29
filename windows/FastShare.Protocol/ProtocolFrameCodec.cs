using System.Buffers.Binary;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace FastShare.Protocol;

/// <summary>Length-prefixed control frames. File bytes stream outside these frames.</summary>
public static class ProtocolFrameCodec
{
    public const int MaxFrameBytes = 1_048_576;

    public static byte[] Encode(ReadOnlySpan<byte> payload)
    {
        if (payload.Length is < 1 or > MaxFrameBytes)
            throw new ArgumentException("Invalid control frame length", nameof(payload));

        var frame = new byte[sizeof(int) + payload.Length];
        BinaryPrimitives.WriteUInt32BigEndian(frame.AsSpan(0, sizeof(int)), checked((uint)payload.Length));
        payload.CopyTo(frame.AsSpan(sizeof(int)));
        return frame;
    }

    public static byte[] Decode(ReadOnlySpan<byte> frame)
    {
        if (frame.Length < sizeof(int))
            throw new ArgumentException("Truncated control frame header", nameof(frame));

        var length = BinaryPrimitives.ReadUInt32BigEndian(frame[..sizeof(int)]);
        if (length is < 1 or > MaxFrameBytes)
            throw new ArgumentException("Invalid control frame length", nameof(frame));
        if (frame.Length != sizeof(int) + length)
            throw new ArgumentException("Control frame length mismatch", nameof(frame));

        return frame[sizeof(int)..].ToArray();
    }

    public static async Task WriteAsync(Stream output, ReadOnlyMemory<byte> payload, CancellationToken cancellationToken)
    {
        if (payload.Length is < 1 or > MaxFrameBytes)
            throw new ArgumentException("Invalid control frame length", nameof(payload));

        var header = new byte[sizeof(int)];
        BinaryPrimitives.WriteUInt32BigEndian(header, checked((uint)payload.Length));
        await output.WriteAsync(header, cancellationToken).ConfigureAwait(false);
        await output.WriteAsync(payload, cancellationToken).ConfigureAwait(false);
        await output.FlushAsync(cancellationToken).ConfigureAwait(false);
    }

    public static async Task<byte[]> ReadAsync(Stream input, CancellationToken cancellationToken)
    {
        var header = new byte[sizeof(int)];
        await ReadExactlyAsync(input, header, cancellationToken).ConfigureAwait(false);
        var length = BinaryPrimitives.ReadUInt32BigEndian(header);
        if (length is < 1 or > MaxFrameBytes)
            throw new ArgumentException("Invalid control frame length", nameof(input));

        var payload = new byte[checked((int)length)];
        await ReadExactlyAsync(input, payload, cancellationToken).ConfigureAwait(false);
        return payload;
    }

    private static async Task ReadExactlyAsync(Stream input, Memory<byte> destination, CancellationToken cancellationToken)
    {
        var offset = 0;
        while (offset < destination.Length)
        {
            var read = await input.ReadAsync(destination[offset..], cancellationToken).ConfigureAwait(false);
            if (read == 0)
                throw new EndOfStreamException("Peer closed during a control frame");
            offset += read;
        }
    }
}

/// <summary>Validates and compactly encodes JSON control objects.</summary>
public static class ProtocolMessageCodec
{
    private static readonly JsonSerializerOptions Options = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = false,
        MaxDepth = 32,
    };

    public static byte[] Encode(string message)
    {
        using var document = ParseObject(message);
        var bytes = JsonSerializer.SerializeToUtf8Bytes(document.RootElement);
        if (bytes.Length is < 1 or > ProtocolFrameCodec.MaxFrameBytes)
            throw new ArgumentException("Protocol JSON exceeds the maximum frame size", nameof(message));
        return bytes;
    }

    public static string Decode(ReadOnlySpan<byte> payload)
    {
        if (payload.Length is < 1 or > ProtocolFrameCodec.MaxFrameBytes)
            throw new ArgumentException("Invalid protocol JSON size", nameof(payload));
        using var document = ParseObject(System.Text.Encoding.UTF8.GetString(payload));
        return JsonSerializer.Serialize(document.RootElement);
    }

    public static byte[] Serialize<T>(T message)
    {
        var bytes = JsonSerializer.SerializeToUtf8Bytes(message, Options);
        if (bytes.Length is < 1 or > ProtocolFrameCodec.MaxFrameBytes)
            throw new ArgumentException("Protocol JSON exceeds the maximum frame size", nameof(message));
        using var document = ParseObject(System.Text.Encoding.UTF8.GetString(bytes));
        if (!document.RootElement.TryGetProperty("type", out var type) || type.ValueKind != JsonValueKind.String)
            throw new ArgumentException("Protocol message must contain a string type", nameof(message));
        return bytes;
    }

    public static T Deserialize<T>(ReadOnlySpan<byte> payload)
    {
        var json = Decode(payload);
        using var document = ParseObject(json);
        if (!document.RootElement.TryGetProperty("type", out var type) || type.ValueKind != JsonValueKind.String)
            throw new ArgumentException("Protocol message must contain a string type", nameof(payload));
        try
        {
            return JsonSerializer.Deserialize<T>(json, Options)
                ?? throw new ArgumentException("Protocol message is empty", nameof(payload));
        }
        catch (JsonException error)
        {
            throw new ArgumentException("Invalid protocol message fields", nameof(payload), error);
        }
    }

    private static JsonDocument ParseObject(string message)
    {
        try
        {
            var document = JsonDocument.Parse(message, new JsonDocumentOptions
            {
                AllowTrailingCommas = false,
                CommentHandling = JsonCommentHandling.Disallow,
                MaxDepth = 32,
            });
            if (document.RootElement.ValueKind != JsonValueKind.Object)
            {
                document.Dispose();
                throw new ArgumentException("Protocol message must be a JSON object", nameof(message));
            }
            return document;
        }
        catch (JsonException error)
        {
            throw new ArgumentException("Invalid protocol JSON object", nameof(message), error);
        }
    }
}
