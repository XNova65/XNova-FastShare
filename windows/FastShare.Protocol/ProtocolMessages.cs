using System.Text.Json;
using System.Text.Json.Serialization;

namespace FastShare.Protocol;

public static class ProtocolVersion
{
    public const int Current = 1;
}

public sealed record HelloMessage(
    string Type,
    int ProtocolVersion,
    string SessionId,
    string SenderDeviceId,
    string SenderName);

public sealed record HelloAckMessage(
    string Type,
    int ProtocolVersion,
    string SessionId,
    string ReceiverDeviceId,
    string ReceiverName);

/// <summary>
/// <paramref name="Previews"/> is optional: <c>[{"name", "jpeg"}]</c> (see <see cref="OfferPreviews"/>). It is kept as raw JSON so
/// that a malformed one can never fail the offer; older devices ignore it.
/// </summary>
public sealed record OfferMessage(string Type, string SessionId, IReadOnlyList<TransferFile> Files,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] JsonElement? Previews = null);

/// <summary>A device that isn't paired asks, before any direct link, whether these files are wanted. Previews as in an offer.</summary>
public sealed record LinkAskMessage(string Type, string SessionId, string SenderName, IReadOnlyList<TransferFile> Files,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] JsonElement? Previews = null);

/// <summary>"accepted", "declined", or "unavailable" (offer over Wi-Fi as before).</summary>
public sealed record LinkAnswerMessage(string Type, string SessionId, string Answer);

public sealed record TransferFile(
    string FileId,
    string DisplayName,
    string MimeType,
    long SizeBytes,
    string? Sha256 = null,
    string? Folder = null);

public sealed record DecisionMessage(string Type, string SessionId, bool Accepted, string? Reason = null);

public sealed record ResumeMessage(string Type, string SessionId, IReadOnlyList<ResumeOffset> Files);

public sealed record ResumeOffset(string FileId, long OffsetBytes);

public sealed record FileStartMessage(string Type, string FileId, long OffsetBytes, long LengthBytes);

public sealed record FileCompleteMessage(string Type, string FileId, string Sha256);

public sealed record AckMessage(string Type, string FileId, long VerifiedBytes);

public sealed record CancelMessage(string Type, string SessionId, string Reason);

public sealed record CancelledMessage(string Type, string SessionId);

public sealed record CompleteMessage(string Type, string SessionId, int CompletedFileCount);

public sealed record ErrorMessage(string Type, string Code, string Message);

/// <summary>A paired phone asks this PC to lock Windows now (<c>{"type":"lockPc"}</c>). Older PCs close the connection.</summary>
public sealed record LockPcRequestMessage(string Type);

/// <summary>
/// The PC's answer to <see cref="LockPcRequestMessage"/>: <paramref name="Locked"/> is true when the PC is locked now
/// (<paramref name="Reason"/> "alreadyLocked" if it already was); otherwise <paramref name="Reason"/> says why not.
/// </summary>
public sealed record LockPcResultMessage(string Type, bool Locked,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? Reason = null);

/// <summary>The words a <see cref="LockPcResultMessage"/> uses for its reason.</summary>
public static class LockPcReason
{
    public const string NotPaired = "notPaired";
    public const string Off = "off";
    public const string TooSoon = "tooSoon";
    public const string AlreadyLocked = "alreadyLocked";
    public const string Failed = "failed";
}
