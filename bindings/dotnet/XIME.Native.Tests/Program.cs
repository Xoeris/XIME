using XIME.Interop.PInvoke;

static void Check(bool ok, string what)
{
    if (!ok) throw new Exception("FAIL: " + what);
}

Check(Xime.LibraryAbiVersion == Xime.AbiVersion, "ABI version");
Check(Xime.VersionString == "0.2.0", "version string");
Check(Xime.StatusString(XimeStatus.AbiMismatch) == "ABI version mismatch", "status string");

var context = XimeContext.Create();
Check(!context.IsClosed, "open");
context.Dispose();
context.Dispose();
Check(context.IsClosed, "closed");

try
{
    XimeContext.Create(1u << 16);
    Check(false, "mismatch must throw");
}
catch (XimeException e)
{
    Check(e.Status == XimeStatus.AbiMismatch, "mismatch status");
}

Console.WriteLine("P/Invoke binding ok");
