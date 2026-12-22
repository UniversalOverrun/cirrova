using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Text;

namespace Cirrova;

/// <summary>
/// Clés S3 dans le Gestionnaire d'identification Windows (chiffrées par DPAPI pour le compte courant),
/// une entrée par lecteur. Rien n'est écrit sur disque par l'appli.
/// </summary>
public static class Identifiants
{
    private const int CRED_TYPE_GENERIC = 1;
    private const int CRED_PERSIST_LOCAL_MACHINE = 2;

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct CREDENTIAL
    {
        public int Flags;
        public int Type;
        public string TargetName;
        public string? Comment;
        public System.Runtime.InteropServices.ComTypes.FILETIME LastWritten;
        public int CredentialBlobSize;
        public IntPtr CredentialBlob;
        public int Persist;
        public int AttributeCount;
        public IntPtr Attributes;
        public string? TargetAlias;
        public string UserName;
    }

    [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool CredWriteW(ref CREDENTIAL cred, int flags);

    [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool CredReadW(string target, int type, int flags, out IntPtr cred);

    [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool CredDeleteW(string target, int type, int flags);

    [DllImport("advapi32.dll")]
    private static extern void CredFree(IntPtr buffer);

    public static void Enregistrer(string cible, string cleAcces, string cleSecrete)
    {
        var blob = Encoding.Unicode.GetBytes(cleSecrete);
        var p = Marshal.AllocHGlobal(blob.Length);
        try
        {
            Marshal.Copy(blob, 0, p, blob.Length);
            var c = new CREDENTIAL
            {
                Type = CRED_TYPE_GENERIC,
                TargetName = cible,
                UserName = cleAcces,
                CredentialBlob = p,
                CredentialBlobSize = blob.Length,
                Persist = CRED_PERSIST_LOCAL_MACHINE
            };
            if (!CredWriteW(ref c, 0)) throw new Win32Exception(Marshal.GetLastWin32Error());
        }
        finally
        {
            Array.Clear(blob);
            Marshal.FreeHGlobal(p);
        }
    }

    public static (string CleAcces, string CleSecrete)? Lire(string cible)
    {
        if (!CredReadW(cible, CRED_TYPE_GENERIC, 0, out var p)) return null;
        try
        {
            var c = Marshal.PtrToStructure<CREDENTIAL>(p);
            var secret = c.CredentialBlobSize > 0 ? Marshal.PtrToStringUni(c.CredentialBlob, c.CredentialBlobSize / 2) : "";
            return (c.UserName ?? "", secret);
        }
        finally { CredFree(p); }
    }

    public static void Supprimer(string cible) => CredDeleteW(cible, CRED_TYPE_GENERIC, 0);
}
