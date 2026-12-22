// Icônes d'état Cirrova dans l'Explorateur (IShellIconOverlayIdentifier).
// Trois classes : verrouillé par un autre PC (cadenas), envoi en attente (flèches), synchronisé (coche).
// Lit %LOCALAPPDATA%\Cirrova\etat-explorateur.txt, écrit par l'appli. Aucune connexion réseau.
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <shlobj.h>
#include <shlwapi.h>
#include <string>
#include <vector>
#include <unordered_set>

static HMODULE g_module = nullptr;
static LONG g_refs = 0;

// {7B1E2C40-5A31-4C8E-9F10-2C0A11D0C001..3}
static const GUID CLSID_Overlay[3] = {
    {0x7b1e2c40, 0x5a31, 0x4c8e, {0x9f, 0x10, 0x2c, 0x0a, 0x11, 0xd0, 0xc0, 0x01}},
    {0x7b1e2c40, 0x5a31, 0x4c8e, {0x9f, 0x10, 0x2c, 0x0a, 0x11, 0xd0, 0xc0, 0x02}},
    {0x7b1e2c40, 0x5a31, 0x4c8e, {0x9f, 0x10, 0x2c, 0x0a, 0x11, 0xd0, 0xc0, 0x03}},
};
static const wchar_t* g_icones[3] = { L"verrou.ico", L"envoi.ico", L"synchro.ico" };

// ---------- État partagé, rechargé au plus une fois par seconde ----------
struct Racine { std::wstring prefixe; int id; };
static SRWLOCK g_verrou = SRWLOCK_INIT;
static std::vector<Racine> g_racines;
static std::unordered_set<std::wstring> g_envoi, g_envoiDossiers, g_verrouille;
static FILETIME g_dateFichier = {};
static ULONGLONG g_dernierControle = 0;

static std::wstring Minuscules(std::wstring s) { if (!s.empty()) CharLowerBuffW(&s[0], (DWORD)s.size()); return s; }

static std::wstring CheminEtat()
{
    wchar_t base[MAX_PATH];
    if (FAILED(SHGetFolderPathW(nullptr, CSIDL_LOCAL_APPDATA, nullptr, 0, base))) return L"";
    return std::wstring(base) + L"\\Cirrova\\etat-explorateur.txt";
}

static void Recharger()
{
    ULONGLONG t = GetTickCount64();
    AcquireSRWLockShared(&g_verrou);
    bool recent = t - g_dernierControle < 1000;
    ReleaseSRWLockShared(&g_verrou);
    if (recent) return;

    AcquireSRWLockExclusive(&g_verrou);
    if (t - g_dernierControle < 1000) { ReleaseSRWLockExclusive(&g_verrou); return; }
    g_dernierControle = t;
    std::wstring f = CheminEtat();
    WIN32_FILE_ATTRIBUTE_DATA a;
    if (f.empty() || !GetFileAttributesExW(f.c_str(), GetFileExInfoStandard, &a))
    {
        g_racines.clear(); g_envoi.clear(); g_envoiDossiers.clear(); g_verrouille.clear();
        g_dateFichier = {};
        ReleaseSRWLockExclusive(&g_verrou);
        return;
    }
    if (CompareFileTime(&a.ftLastWriteTime, &g_dateFichier) == 0) { ReleaseSRWLockExclusive(&g_verrou); return; }

    HANDLE h = CreateFileW(f.c_str(), GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                           nullptr, OPEN_EXISTING, 0, nullptr);
    if (h == INVALID_HANDLE_VALUE) { ReleaseSRWLockExclusive(&g_verrou); return; }
    std::string octets;
    DWORD taille = GetFileSize(h, nullptr), lu = 0;
    if (taille != INVALID_FILE_SIZE && taille < 64 * 1024 * 1024)
    {
        octets.resize(taille);
        if (!ReadFile(h, taille ? &octets[0] : nullptr, taille, &lu, nullptr)) lu = 0;
        octets.resize(lu);
    }
    CloseHandle(h);
    g_dateFichier = a.ftLastWriteTime;

    std::wstring texte;
    if (!octets.empty())
    {
        int n = MultiByteToWideChar(CP_UTF8, 0, octets.data(), (int)octets.size(), nullptr, 0);
        texte.resize(n);
        MultiByteToWideChar(CP_UTF8, 0, octets.data(), (int)octets.size(), &texte[0], n);
    }
    g_racines.clear(); g_envoi.clear(); g_envoiDossiers.clear(); g_verrouille.clear();
    size_t p = 0;
    while (p < texte.size())
    {
        size_t fin = texte.find(L'\n', p);
        if (fin == std::wstring::npos) fin = texte.size();
        std::wstring ligne = texte.substr(p, fin - p);
        p = fin + 1;
        if (!ligne.empty() && ligne.back() == L'\r') ligne.pop_back();
        // Format : TYPE|id|chemin   (R = racine, E = envoi en attente, V = verrouillé par un autre PC)
        size_t a1 = ligne.find(L'|');
        if (a1 == std::wstring::npos) continue;
        size_t a2 = ligne.find(L'|', a1 + 1);
        if (a2 == std::wstring::npos) continue;
        std::wstring type = ligne.substr(0, a1), id = ligne.substr(a1 + 1, a2 - a1 - 1);
        std::wstring chemin = Minuscules(ligne.substr(a2 + 1));
        if (type == L"R") g_racines.push_back({ chemin, _wtoi(id.c_str()) });
        else
        {
            std::wstring cle = id + L"|" + chemin;
            if (type == L"V") g_verrouille.insert(cle);
            else if (type == L"E")
            {
                g_envoi.insert(cle);
                // Les dossiers parents d'un fichier en attente montrent aussi les flèches.
                size_t s = chemin.rfind(L'\\');
                while (s != std::wstring::npos && s > 0)
                {
                    chemin.resize(s);
                    if (!g_envoiDossiers.insert(id + L"|" + chemin).second) break;
                    s = chemin.rfind(L'\\');
                }
            }
        }
    }
    ReleaseSRWLockExclusive(&g_verrou);
}

// 0 = verrouillé, 1 = envoi en attente, 2 = synchronisé, -1 = pas un fichier de l'appli.
static int Etat(LPCWSTR chemin)
{
    if (!chemin || !chemin[0]) return -1;
    Recharger();
    std::wstring c = Minuscules(chemin);
    int res = -1;
    AcquireSRWLockShared(&g_verrou);
    for (const auto& r : g_racines)
    {
        if (c.size() <= r.prefixe.size() || c.compare(0, r.prefixe.size(), r.prefixe) != 0) continue;
        std::wstring rel = c.substr(r.prefixe.size());
        while (!rel.empty() && rel.back() == L'\\') rel.pop_back();
        if (rel.empty()) break;
        std::wstring cle = std::to_wstring(r.id) + L"|" + rel;
        if (g_verrouille.count(cle)) res = 0;
        else if (g_envoi.count(cle) || g_envoiDossiers.count(cle)) res = 1;
        else res = 2;
        break;
    }
    ReleaseSRWLockShared(&g_verrou);
    return res;
}

// ---------- Classe COM ----------
class Overlay : public IShellIconOverlayIdentifier
{
    LONG _refs = 1;
    int _type;
public:
    explicit Overlay(int type) : _type(type) { InterlockedIncrement(&g_refs); }
    virtual ~Overlay() { InterlockedDecrement(&g_refs); }

    STDMETHODIMP QueryInterface(REFIID riid, void** ppv) override
    {
        if (!ppv) return E_POINTER;
        if (riid == IID_IUnknown || riid == IID_IShellIconOverlayIdentifier) { *ppv = this; AddRef(); return S_OK; }
        *ppv = nullptr;
        return E_NOINTERFACE;
    }
    STDMETHODIMP_(ULONG) AddRef() override { return InterlockedIncrement(&_refs); }
    STDMETHODIMP_(ULONG) Release() override { LONG r = InterlockedDecrement(&_refs); if (!r) delete this; return r; }

    STDMETHODIMP IsMemberOf(LPCWSTR pwszPath, DWORD) override
    {
        return Etat(pwszPath) == _type ? S_OK : S_FALSE;
    }
    STDMETHODIMP GetOverlayInfo(LPWSTR pwszIconFile, int cchMax, int* pIndex, DWORD* pdwFlags) override
    {
        wchar_t dll[MAX_PATH];
        DWORD n = GetModuleFileNameW(g_module, dll, MAX_PATH);
        if (!n || n >= MAX_PATH) return E_FAIL;
        std::wstring s(dll, n);
        s = s.substr(0, s.rfind(L'\\') + 1) + g_icones[_type];
        if ((int)s.size() + 1 > cchMax) return E_FAIL;
        lstrcpynW(pwszIconFile, s.c_str(), cchMax);
        *pIndex = 0;
        *pdwFlags = ISIOI_ICONFILE | ISIOI_ICONINDEX;
        return S_OK;
    }
    STDMETHODIMP GetPriority(int* pPriority) override { *pPriority = _type; return S_OK; }
};

class Fabrique : public IClassFactory
{
    LONG _refs = 1;
    int _type;
public:
    explicit Fabrique(int type) : _type(type) { InterlockedIncrement(&g_refs); }
    virtual ~Fabrique() { InterlockedDecrement(&g_refs); }
    STDMETHODIMP QueryInterface(REFIID riid, void** ppv) override
    {
        if (!ppv) return E_POINTER;
        if (riid == IID_IUnknown || riid == IID_IClassFactory) { *ppv = this; AddRef(); return S_OK; }
        *ppv = nullptr;
        return E_NOINTERFACE;
    }
    STDMETHODIMP_(ULONG) AddRef() override { return InterlockedIncrement(&_refs); }
    STDMETHODIMP_(ULONG) Release() override { LONG r = InterlockedDecrement(&_refs); if (!r) delete this; return r; }
    STDMETHODIMP CreateInstance(IUnknown* outer, REFIID riid, void** ppv) override
    {
        if (outer) return CLASS_E_NOAGGREGATION;
        Overlay* o = new (std::nothrow) Overlay(_type);
        if (!o) return E_OUTOFMEMORY;
        HRESULT hr = o->QueryInterface(riid, ppv);
        o->Release();
        return hr;
    }
    STDMETHODIMP LockServer(BOOL verrouiller) override
    {
        if (verrouiller) InterlockedIncrement(&g_refs); else InterlockedDecrement(&g_refs);
        return S_OK;
    }
};

extern "C" BOOL WINAPI DllMain(HINSTANCE h, DWORD raison, LPVOID)
{
    if (raison == DLL_PROCESS_ATTACH) { g_module = h; DisableThreadLibraryCalls(h); }
    return TRUE;
}

extern "C" __declspec(dllexport) HRESULT __stdcall DllGetClassObject(REFCLSID clsid, REFIID riid, void** ppv)
{
    if (!ppv) return E_POINTER;
    *ppv = nullptr;
    for (int i = 0; i < 3; i++)
        if (IsEqualCLSID(clsid, CLSID_Overlay[i]))
        {
            Fabrique* f = new (std::nothrow) Fabrique(i);
            if (!f) return E_OUTOFMEMORY;
            HRESULT hr = f->QueryInterface(riid, ppv);
            f->Release();
            return hr;
        }
    return CLASS_E_CLASSNOTAVAILABLE;
}

extern "C" __declspec(dllexport) HRESULT __stdcall DllCanUnloadNow() { return g_refs == 0 ? S_OK : S_FALSE; }
