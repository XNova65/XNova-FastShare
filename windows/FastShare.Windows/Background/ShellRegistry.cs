using Microsoft.Win32;

namespace FastShare.Windows.Background;

/// <summary>The few registry operations the right-click menu needs, so tests can use a fake instead of HKCU.</summary>
public interface IShellRegistry
{
    /// <summary>Sets a value (a string, or an int as a DWORD), making the key if needed. An empty name is the default value.</summary>
    void Write(string key, string name, object value);

    void DeleteTree(string key);
}

/// <summary>HKEY_CURRENT_USER: per-user, so no admin rights are needed.</summary>
public sealed class CurrentUserRegistry : IShellRegistry
{
    public static readonly CurrentUserRegistry Shared = new();

    public void Write(string key, string name, object value)
    {
        using var opened = Registry.CurrentUser.CreateSubKey(key);
        opened.SetValue(name, value, value is int ? RegistryValueKind.DWord : RegistryValueKind.String);
    }

    public void DeleteTree(string key) => Registry.CurrentUser.DeleteSubKeyTree(key, throwOnMissingSubKey: false);
}
