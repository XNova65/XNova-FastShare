using System.IO;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;

namespace FastShare.Windows.Networking;

/// <summary>
/// This PC's permanent identity. The private key stays on this PC, encrypted for the signed-in
/// Windows user. "My device" trust is tied to this key, never to a name another device could copy.
/// </summary>
public sealed class DeviceIdentity : IDisposable
{
    private DeviceIdentity(X509Certificate2 certificate)
    {
        Certificate = certificate;
        Fingerprint = FingerprintOf(certificate);
    }

    public X509Certificate2 Certificate { get; }
    public string Fingerprint { get; }

    /// <summary>Stable ID shown in discovery. Also the receiver session ID, so a sleeping device can be reached directly.</summary>
    public string DeviceId => Fingerprint[..32];

    public static string FingerprintOf(X509Certificate certificate) =>
        Convert.ToHexString(SHA256.HashData(certificate.GetRawCertData())).ToLowerInvariant();

    public static DeviceIdentity CreateEphemeral() => new(Load(CreatePkcs12()));

    public static DeviceIdentity LoadOrCreate(string directory)
    {
        Directory.CreateDirectory(directory);
        var path = Path.Combine(directory, "identity.bin");
        if (File.Exists(path))
        {
            try
            {
                var certificate = Load(ProtectedData.Unprotect(File.ReadAllBytes(path), null, DataProtectionScope.CurrentUser));
                if (certificate.HasPrivateKey && certificate.NotAfter > DateTime.Now.AddDays(1)) return new DeviceIdentity(certificate);
                certificate.Dispose();
            }
            catch (CryptographicException) { }
        }
        var pkcs12 = CreatePkcs12();
        try
        {
            var temporary = path + ".tmp";
            File.WriteAllBytes(temporary, ProtectedData.Protect(pkcs12, null, DataProtectionScope.CurrentUser));
            File.Move(temporary, path, overwrite: true);
            return new DeviceIdentity(Load(pkcs12));
        }
        finally { CryptographicOperations.ZeroMemory(pkcs12); }
    }

    public void Dispose() => Certificate.Dispose();

    private static X509Certificate2 Load(byte[] pkcs12) =>
        X509CertificateLoader.LoadPkcs12(pkcs12, null, X509KeyStorageFlags.UserKeySet);

    private static byte[] CreatePkcs12()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest("CN=FastShare Device", key, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            [new Oid("1.3.6.1.5.5.7.3.1"), new Oid("1.3.6.1.5.5.7.3.2")], false));
        using var certificate = request.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddYears(20));
        return certificate.Export(X509ContentType.Pfx);
    }
}
