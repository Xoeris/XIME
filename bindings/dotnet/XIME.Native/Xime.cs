using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace XIME.Interop.PInvoke;

/// <summary>Status codes of the XIME C ABI (xime_status).</summary>
public enum XimeStatus
{
    Ok = 0,
    InvalidArgument = 1,
    OutOfMemory = 2,
    AbiMismatch = 3,
    Unsupported = 4,
    BackendFailure = 5,
    NotReady = 6,
}

public sealed class XimeException(XimeStatus status)
    : Exception($"{Describe(status)} (status {(int)status})")
{
    public XimeStatus Status { get; } = status;

    // The media library works without xime_core, which holds the status texts.
    private static string Describe(XimeStatus status)
    {
        try { return Xime.StatusString(status); }
        catch (DllNotFoundException) { return status.ToString(); }
    }
}

/// <summary>.NET access to the XIME C ABI. The xime_core native library must be loadable.</summary>
public static class Xime
{
    /// <summary>ABI version these bindings were written against: (major &lt;&lt; 16) | minor.</summary>
    public const uint AbiVersion = 2;

    public static uint LibraryAbiVersion => NativeMethods.xime_abi_version();

    public static string VersionString => Marshal.PtrToStringUTF8(NativeMethods.xime_version_string())!;

    public static string StatusString(XimeStatus status) =>
        Marshal.PtrToStringUTF8(NativeMethods.xime_status_string((int)status))!;
}

/// <summary>Owns one native xime_context. Dispose it when done.</summary>
public sealed class XimeContext : IDisposable
{
    private readonly XimeContextHandle _handle;

    private XimeContext(XimeContextHandle handle) => _handle = handle;

    public static XimeContext Create(uint abiVersion = Xime.AbiVersion)
    {
        var status = (XimeStatus)NativeMethods.xime_context_create(abiVersion, out var handle);
        if (status == XimeStatus.Ok) return new XimeContext(handle);
        handle.Dispose();
        throw new XimeException(status);
    }

    public bool IsClosed => _handle.IsClosed;

    public void Dispose() => _handle.Dispose();
}

internal sealed class XimeContextHandle : SafeHandleZeroOrMinusOneIsInvalid
{
    public XimeContextHandle() : base(ownsHandle: true) { }

    protected override bool ReleaseHandle()
    {
        NativeMethods.xime_context_destroy(handle);
        return true;
    }
}

internal static partial class NativeMethods
{
    private const string Library = "xime_core";

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial uint xime_abi_version();

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial IntPtr xime_version_string();

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial IntPtr xime_status_string(int status);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_context_create(uint abiVersion, out XimeContextHandle context);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_context_destroy(IntPtr context);
}
