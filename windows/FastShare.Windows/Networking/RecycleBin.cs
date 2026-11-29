using System.Runtime.InteropServices;

namespace FastShare.Windows.Networking;

/// <summary>Sends a file or folder to the Windows Recycle Bin, quietly, so it can be restored from there.</summary>
internal static class RecycleBin
{
    private const uint FoDelete = 3;
    private const ushort Silent = 0x0004, NoConfirmation = 0x0010, AllowUndo = 0x0040, NoErrorUi = 0x0400;

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct ShFileOpStruct
    {
        public IntPtr Window;
        public uint Function;
        [MarshalAs(UnmanagedType.LPWStr)] public string From;
        [MarshalAs(UnmanagedType.LPWStr)] public string? To;
        public ushort Flags;
        [MarshalAs(UnmanagedType.Bool)] public bool AnyOperationsAborted;
        public IntPtr NameMappings;
        [MarshalAs(UnmanagedType.LPWStr)] public string? ProgressTitle;
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode)]
    private static extern int SHFileOperationW(ref ShFileOpStruct operation);

    public static bool Send(string path, bool isFolder)
    {
        var operation = new ShFileOpStruct
        {
            Function = FoDelete,
            From = path + "\0", // the list of names ends with two nulls: the string's own and this one
            Flags = (ushort)(AllowUndo | NoConfirmation | Silent | NoErrorUi),
        };
        try { return SHFileOperationW(ref operation) == 0 && !operation.AnyOperationsAborted; }
        catch (Exception error) when (error is DllNotFoundException or EntryPointNotFoundException or MarshalDirectiveException) { return false; }
    }
}
