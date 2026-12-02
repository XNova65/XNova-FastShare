using System.Text;

namespace FastShare.Protocol.Tests;

public class LockPcMessagesTests
{
    [Fact]
    public void ReadsThePhonesLockRequest()
    {
        var request = ProtocolMessageCodec.Deserialize<LockPcRequestMessage>("""{"type":"lockPc"}"""u8.ToArray());
        Assert.Equal("lockPc", request.Type);
    }

    [Fact]
    public void ALockRequestCarriesNothingButItsType()
    {
        var json = Encoding.UTF8.GetString(ProtocolMessageCodec.Serialize(new LockPcRequestMessage("lockPc")));
        Assert.Equal("""{"type":"lockPc"}""", json);
    }

    [Fact]
    public void ADoneAnswerSaysLockedWithNoReason()
    {
        var json = Encoding.UTF8.GetString(ProtocolMessageCodec.Serialize(new LockPcResultMessage("lockPcResult", true)));
        Assert.Equal("""{"type":"lockPcResult","locked":true}""", json);
    }

    [Fact]
    public void ARefusalCarriesItsReason()
    {
        var json = Encoding.UTF8.GetString(ProtocolMessageCodec.Serialize(
            new LockPcResultMessage("lockPcResult", false, LockPcReason.NotPaired)));
        Assert.Equal("""{"type":"lockPcResult","locked":false,"reason":"notPaired"}""", json);

        var again = ProtocolMessageCodec.Deserialize<LockPcResultMessage>(Encoding.UTF8.GetBytes(json));
        Assert.False(again.Locked);
        Assert.Equal("notPaired", again.Reason);
    }

    [Fact]
    public void ReasonsAreTheDocumentedWords()
    {
        Assert.Equal(["notPaired", "off", "tooSoon", "alreadyLocked", "failed"],
            new[] { LockPcReason.NotPaired, LockPcReason.Off, LockPcReason.TooSoon, LockPcReason.AlreadyLocked, LockPcReason.Failed });
    }
}
