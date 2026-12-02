using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Text;

namespace XIME.Interop.PInvoke;

public readonly record struct FileChecksumsResult(string Md5, string Sha1, string Sha256, string Crc32);

/// <summary>P/Invoke wrapper for <c>xime_file_checksums</c> in <c>xime_files_c</c>.</summary>
public static unsafe partial class FileChecksums
{
    [StructLayout(LayoutKind.Sequential)]
    private struct NativeResult
    {
        public fixed byte Md5[33];
        public fixed byte Sha1[41];
        public fixed byte Sha256[65];
        public fixed byte Crc32[9];
    }

    [LibraryImport("xime_files_c")]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    private static partial int xime_file_checksums(byte* path, nuint pathLength, out NativeResult result);

    [LibraryImport("xime_files_c")]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    private static partial int xime_file_split(byte* srcPath, nuint srcLen, ulong partBytes, byte* outDir, nuint outDirLen, out int outParts);

    [LibraryImport("xime_files_c")]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    private static partial int xime_file_merge(byte* firstPartPath, nuint firstLen, byte* outPath, nuint outLen);

    public static int Split(string srcPath, ulong partBytes, string outDir)
    {
        var s = Encoding.UTF8.GetBytes(srcPath);
        var d = Encoding.UTF8.GetBytes(outDir);
        fixed (byte* ps = s)
        fixed (byte* pd = d)
        {
            var status = xime_file_split(ps, (nuint)s.Length, partBytes, pd, (nuint)d.Length, out var parts);
            if (status != 0) throw new XimeException((XimeStatus)status);
            return parts;
        }
    }

    public static void Merge(string firstPartPath, string outPath)
    {
        var f = Encoding.UTF8.GetBytes(firstPartPath);
        var o = Encoding.UTF8.GetBytes(outPath);
        fixed (byte* pf = f)
        fixed (byte* po = o)
        {
            var status = xime_file_merge(pf, (nuint)f.Length, po, (nuint)o.Length);
            if (status != 0) throw new XimeException((XimeStatus)status);
        }
    }

    public static FileChecksumsResult Compute(string path)
    {
        if (string.IsNullOrEmpty(path)) throw new XimeException(XimeStatus.InvalidArgument);
        var utf8 = Encoding.UTF8.GetBytes(path);
        fixed (byte* ptr = utf8)
        {
            var status = xime_file_checksums(ptr, (nuint)utf8.Length, out var raw);
            if (status != 0) throw new XimeException((XimeStatus)status);
            return new FileChecksumsResult(
                Encoding.ASCII.GetString(raw.Md5, 32),
                Encoding.ASCII.GetString(raw.Sha1, 40),
                Encoding.ASCII.GetString(raw.Sha256, 64),
                Encoding.ASCII.GetString(raw.Crc32, 8));
        }
    }
}
