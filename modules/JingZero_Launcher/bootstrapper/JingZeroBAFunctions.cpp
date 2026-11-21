// JingZeroBAFunctions.cpp
// Native zero-dependency BAFunctions plugin for WiX v5 Standard Bootstrapper Application
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <objbase.h>
#include <msiquery.h>
#include <commctrl.h>
#include <uxtheme.h>
#include <gdiplus.h>
#include <strsafe.h>
#include <wchar.h>
#include <wctype.h>

#include <dutil.h>
#include <IBootstrapperEngine.h>
#include <IBootstrapperApplication.h>
#include <BAFunctions.h>
#include <IBAFunctions.h>
#include <BalBaseBAFunctions.h>
#include <BalBaseBAFunctionsProc.h>

#pragma comment(lib, "user32.lib")
#pragma comment(lib, "gdi32.lib")
#pragma comment(lib, "comctl32.lib")
#pragma comment(lib, "uxtheme.lib")
#pragma comment(lib, "gdiplus.lib")
#pragma comment(lib, "advapi32.lib")

static HMODULE g_hModule = NULL;
static HBRUSH g_hPanelBrush = NULL;
static HFONT g_hCheckboxFont = NULL;
static ULONG_PTR g_gdiplusToken = 0;
static HBITMAP g_hBgBitmap = NULL;
static HDC g_hdcBg = NULL;
static HBITMAP g_hbmBgOld = NULL;
static HBITMAP g_hBtnDisabledBmp = NULL;
static HDC g_hdcBtnDisabled = NULL;
static HBITMAP g_hbmBtnDisabledOld = NULL;
static const UINT WM_JZL_VALIDATE_PATH = WM_APP + 101;
static const UINT WM_JZL_SYNC_LICENSE  = WM_APP + 102;

class CJingZeroBAFunctions;
static CJingZeroBAFunctions* g_pBAFunctions = NULL;

static void LoadEmbeddedAssets()
{
    WCHAR wzDir[MAX_PATH] = { 0 };
    if (::GetModuleFileNameW(g_hModule, wzDir, MAX_PATH))
    {
        WCHAR* pLastSlash = wcsrchr(wzDir, L'\\');
        if (pLastSlash)
        {
            *(pLastSlash + 1) = L'\0';
            WCHAR wzFont1[MAX_PATH] = { 0 };
            WCHAR wzFont2[MAX_PATH] = { 0 };
            StringCchCopyW(wzFont1, MAX_PATH, wzDir);
            StringCchCatW(wzFont1, MAX_PATH, L"league_spartan_black.ttf");
            StringCchCopyW(wzFont2, MAX_PATH, wzDir);
            StringCchCatW(wzFont2, MAX_PATH, L"concert_one_regular.ttf");

            ::AddFontResourceExW(wzFont1, FR_PRIVATE, 0);
            ::AddFontResourceExW(wzFont2, FR_PRIVATE, 0);

            if (!g_gdiplusToken)
            {
                Gdiplus::GdiplusStartupInput gdiplusStartupInput;
                Gdiplus::GdiplusStartup(&g_gdiplusToken, &gdiplusStartupInput, NULL);
            }
            if (!g_hBgBitmap && g_gdiplusToken)
            {
                WCHAR wzBg[MAX_PATH] = { 0 };
                StringCchCopyW(wzBg, MAX_PATH, wzDir);
                StringCchCatW(wzBg, MAX_PATH, L"installer_background.png");
                Gdiplus::Bitmap* pBmp = Gdiplus::Bitmap::FromFile(wzBg);
                if (pBmp && pBmp->GetLastStatus() == Gdiplus::Ok)
                {
                    pBmp->GetHBITMAP(Gdiplus::Color(98, 57, 44), &g_hBgBitmap);
                    delete pBmp;
                    if (g_hBgBitmap)
                    {
                        HDC hdcScreen = ::GetDC(NULL);
                        g_hdcBg = ::CreateCompatibleDC(hdcScreen);
                        g_hbmBgOld = (HBITMAP)::SelectObject(g_hdcBg, g_hBgBitmap);
                        ::ReleaseDC(NULL, hdcScreen);
                    }
                }
                else if (pBmp)
                {
                    delete pBmp;
                }
            }
            if (!g_hBtnDisabledBmp && g_gdiplusToken)
            {
                WCHAR wzBtnDis[MAX_PATH] = { 0 };
                StringCchCopyW(wzBtnDis, MAX_PATH, wzDir);
                StringCchCatW(wzBtnDis, MAX_PATH, L"btn_next_disabled.png");
                Gdiplus::Bitmap* pDisBmp = Gdiplus::Bitmap::FromFile(wzBtnDis);
                if (pDisBmp && pDisBmp->GetLastStatus() == Gdiplus::Ok)
                {
                    pDisBmp->GetHBITMAP(Gdiplus::Color(98, 57, 44), &g_hBtnDisabledBmp);
                    delete pDisBmp;
                    if (g_hBtnDisabledBmp)
                    {
                        HDC hdcScreen = ::GetDC(NULL);
                        g_hdcBtnDisabled = ::CreateCompatibleDC(hdcScreen);
                        g_hbmBtnDisabledOld = (HBITMAP)::SelectObject(g_hdcBtnDisabled, g_hBtnDisabledBmp);
                        ::ReleaseDC(NULL, hdcScreen);
                    }
                }
                else if (pDisBmp)
                {
                    delete pDisBmp;
                }
            }
        }
    }
}

static void UpdateLabelTextClean(HWND hLabel, LPCWSTR wzText)
{
    if (!hLabel || !::IsWindow(hLabel)) return;
    WCHAR wzCur[512] = { 0 };
    ::GetWindowTextW(hLabel, wzCur, 512);
    if (0 == lstrcmpW(wzCur, wzText ? wzText : L""))
    {
        return;
    }

    ::SetWindowTextW(hLabel, wzText ? wzText : L"");
    if (::IsWindowVisible(hLabel))
    {
        HWND hParent = ::GetParent(hLabel);
        if (hParent)
        {
            RECT rc;
            ::GetWindowRect(hLabel, &rc);
            ::MapWindowPoints(HWND_DESKTOP, hParent, reinterpret_cast<LPPOINT>(&rc), 2);
            ::InvalidateRect(hParent, &rc, TRUE);
        }
        ::InvalidateRect(hLabel, NULL, TRUE);
    }
}

static BOOL IsProcessElevated()
{
    BOOL fElevated = FALSE;
    HANDLE hToken = NULL;
    if (::OpenProcessToken(::GetCurrentProcess(), TOKEN_QUERY, &hToken))
    {
        TOKEN_ELEVATION elevation = { 0 };
        DWORD cbSize = sizeof(TOKEN_ELEVATION);
        if (::GetTokenInformation(hToken, TokenElevation, &elevation, sizeof(elevation), &cbSize))
        {
            fElevated = (elevation.TokenIsElevated != 0);
        }
        ::CloseHandle(hToken);
    }
    return fElevated;
}

static BOOL StartsWithPathPrefixI(LPCWSTR wzPath, LPCWSTR wzPrefix)
{
    if (!wzPath || !wzPrefix || !wzPrefix[0]) return FALSE;
    size_t len = wcslen(wzPrefix);
    if (_wcsnicmp(wzPath, wzPrefix, len) != 0) return FALSE;
    return (wzPath[len] == L'\0' || wzPath[len] == L'\\' || wzPath[len] == L'/');
}

static BOOL IsUnderEnvFolderI(LPCWSTR wzPath, LPCWSTR wzEnvName)
{
    WCHAR wzEnv[MAX_PATH] = { 0 };
    DWORD dw = ::GetEnvironmentVariableW(wzEnvName, wzEnv, MAX_PATH);
    if (dw > 0 && dw < MAX_PATH)
    {
        return StartsWithPathPrefixI(wzPath, wzEnv);
    }
    return FALSE;
}

static BOOL IsReservedDosName(LPCWSTR wzSegment, size_t cch)
{
    // Strip extension if present (CON.txt is also reserved in Windows)
    size_t baseLen = cch;
    for (size_t i = 0; i < cch; ++i)
    {
        if (wzSegment[i] == L'.')
        {
            baseLen = i;
            break;
        }
    }
    WCHAR wzBase[16] = { 0 };
    if (baseLen == 0 || baseLen >= 16) return FALSE;
    wcsncpy_s(wzBase, 16, wzSegment, baseLen);

    static const LPCWSTR rgReserved[] = {
        L"CON", L"PRN", L"AUX", L"NUL",
        L"COM1", L"COM2", L"COM3", L"COM4", L"COM5", L"COM6", L"COM7", L"COM8", L"COM9",
        L"LPT1", L"LPT2", L"LPT3", L"LPT4", L"LPT5", L"LPT6", L"LPT7", L"LPT8", L"LPT9"
    };
    for (int i = 0; i < (int)(sizeof(rgReserved) / sizeof(rgReserved[0])); ++i)
    {
        if (0 == _wcsicmp(wzBase, rgReserved[i])) return TRUE;
    }
    return FALSE;
}

static BOOL TestDirectoryWritable(LPCWSTR wzExistingDir, DWORD* pdwErr)
{
    if (pdwErr) *pdwErr = ERROR_SUCCESS;
    WCHAR wzProbe[MAX_PATH] = { 0 };
    if (FAILED(StringCchPrintfW(wzProbe, MAX_PATH, L"%s\\.jz_write_probe_%lu.tmp", wzExistingDir, ::GetCurrentProcessId())))
    {
        if (pdwErr) *pdwErr = ERROR_FILENAME_EXCED_RANGE;
        return FALSE;
    }
    HANDLE hFile = ::CreateFileW(wzProbe, GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE,
        NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_HIDDEN | FILE_FLAG_DELETE_ON_CLOSE, NULL);
    if (hFile == INVALID_HANDLE_VALUE)
    {
        if (pdwErr) *pdwErr = ::GetLastError();
        return FALSE;
    }
    ::CloseHandle(hFile);
    return TRUE;
}

// Subclass proc for custom 16x16 checkboxes:
// Border: #000055 -> RGB(0x00, 0x00, 0x55)
// Unchecked fill: #674d34 -> RGB(0x67, 0x4D, 0x34)
// Checked fill: #ff004a -> RGB(0xFF, 0x00, 0x4A)
// Checkmark: Cyan 255 (#00FFFF) -> RGB(0x00, 0xFF, 0xFF)
static void NotifyEulaCheckboxChanged();

static LRESULT CALLBACK CheckboxSubclassProc(
    HWND hWnd,
    UINT uMsg,
    WPARAM wParam,
    LPARAM lParam,
    UINT_PTR /*uIdSubclass*/,
    DWORD_PTR dwRefData
    )
{
    switch (uMsg)
    {
    case WM_ERASEBKGND:
        return 1;

    case BM_CLICK:
    case WM_KEYUP:
    case WM_LBUTTONUP:
    case WM_LBUTTONDOWN:
    case WM_MOUSEMOVE:
    case BM_SETCHECK:
    case BM_SETSTATE:
    {
        LRESULT lres = ::DefSubclassProc(hWnd, uMsg, wParam, lParam);
        ::InvalidateRect(hWnd, NULL, FALSE);
        if (dwRefData == 1 && (uMsg == WM_LBUTTONUP || uMsg == WM_KEYUP || uMsg == BM_SETCHECK || uMsg == BM_CLICK))
        {
            NotifyEulaCheckboxChanged();
        }
        return lres;
    }

    case WM_PAINT:
    {
        PAINTSTRUCT ps;
        HDC hdc = ::BeginPaint(hWnd, &ps);
        RECT rc;
        ::GetClientRect(hWnd, &rc);
        int w = rc.right - rc.left;
        int h = rc.bottom - rc.top;

        HDC hdcMem = ::CreateCompatibleDC(hdc);
        HBITMAP hbmMem = ::CreateCompatibleBitmap(hdc, w, h);
        HBITMAP hbmOld = (HBITMAP)::SelectObject(hdcMem, hbmMem);

        HWND hParent = ::GetParent(hWnd);
        if (g_hdcBg && hParent)
        {
            POINT pt = { 0, 0 };
            ::MapWindowPoints(hWnd, hParent, &pt, 1);
            ::BitBlt(hdcMem, 0, 0, w, h, g_hdcBg, pt.x, pt.y, SRCCOPY);
        }
        else
        {
            if (!g_hPanelBrush)
            {
                g_hPanelBrush = ::CreateSolidBrush(RGB(98, 57, 44));
            }
            ::FillRect(hdcMem, &rc, g_hPanelBrush);
        }

        int boxSize = 16;
        int boxX = 0;
        int boxY = (h - boxSize) / 2;
        if (boxY < 0) boxY = 0;

        LRESULT checkState = ::SendMessageW(hWnd, BM_GETCHECK, 0, 0);
        BOOL isChecked = (checkState == BST_CHECKED);

        RECT rcBox = { boxX, boxY, boxX + boxSize, boxY + boxSize };
        HBRUSH hFillBrush = ::CreateSolidBrush(isChecked ? RGB(0xFF, 0x00, 0x4A) : RGB(0x67, 0x4D, 0x34));
        ::FillRect(hdcMem, &rcBox, hFillBrush);
        ::DeleteObject(hFillBrush);

        HBRUSH hBorderBrush = ::CreateSolidBrush(RGB(0x00, 0x00, 0x55));
        ::FrameRect(hdcMem, &rcBox, hBorderBrush);
        RECT rcBoxInner = { boxX + 1, boxY + 1, boxX + boxSize - 1, boxY + boxSize - 1 };
        ::FrameRect(hdcMem, &rcBoxInner, hBorderBrush);
        ::DeleteObject(hBorderBrush);

        if (isChecked)
        {
            // Cyan 255 (#00FFFF) Checkmark
            LOGBRUSH lb = { BS_SOLID, RGB(0x00, 0xFF, 0xFF), 0 };
            HPEN hTickPen = ::ExtCreatePen(PS_GEOMETRIC | PS_SOLID | PS_ENDCAP_ROUND | PS_JOIN_ROUND, 2, &lb, 0, NULL);
            HPEN hOldPen = (HPEN)::SelectObject(hdcMem, hTickPen);

            POINT pts[3] = {
                { boxX + 3,  boxY + 8  },
                { boxX + 6,  boxY + 12 },
                { boxX + 12, boxY + 4  }
            };
            ::Polyline(hdcMem, pts, 3);

            ::SelectObject(hdcMem, hOldPen);
            ::DeleteObject(hTickPen);
        }

        WCHAR wzText[256] = { 0 };
        ::GetWindowTextW(hWnd, wzText, 256);
        if (!g_hCheckboxFont)
        {
            g_hCheckboxFont = ::CreateFontW(-16, 0, 0, 0, FW_NORMAL, FALSE, FALSE, FALSE,
                DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY,
                DEFAULT_PITCH | FF_DONTCARE, L"Concert One");
        }
        HFONT hOldFont = (HFONT)::SelectObject(hdcMem, g_hCheckboxFont);
        ::SetBkMode(hdcMem, TRANSPARENT);
        ::SetTextColor(hdcMem, RGB(255, 255, 255));

        RECT rcText = { boxX + boxSize + 8, 0, rc.right, rc.bottom };
        ::DrawTextW(hdcMem, wzText, -1, &rcText, DT_SINGLELINE | DT_LEFT | DT_VCENTER | DT_NOPREFIX);

        ::SelectObject(hdcMem, hOldFont);

        ::BitBlt(hdc, 0, 0, w, h, hdcMem, 0, 0, SRCCOPY);
        ::SelectObject(hdcMem, hbmOld);
        ::DeleteObject(hbmMem);
        ::DeleteDC(hdcMem);

        ::EndPaint(hWnd, &ps);
        return 0;
    }
    }
    return ::DefSubclassProc(hWnd, uMsg, wParam, lParam);
}

static BOOL IsCheckboxControlName(LPCWSTR wzName)
{
    if (!wzName) return FALSE;
    return (
        0 == lstrcmpW(wzName, L"EulaAcceptCheckbox") ||
        0 == lstrcmpW(wzName, L"CreateDesktopShortcut") ||
        0 == lstrcmpW(wzName, L"CreateStartMenuShortcut") ||
        0 == lstrcmpW(wzName, L"CreateTaskbarShortcut") ||
        0 == lstrcmpW(wzName, L"AddLoneJDKToPath") ||
        0 == lstrcmpW(wzName, L"EnableVulkanRT") ||
        0 == lstrcmpW(wzName, L"EnableJvmOpt") ||
        0 == lstrcmpW(wzName, L"EnableSkiaUi") ||
        0 == lstrcmpW(wzName, L"EnableDevTools")
    );
}

static LRESULT CALLBACK NextButtonSubclassProc(
    HWND hWnd,
    UINT uMsg,
    WPARAM wParam,
    LPARAM lParam,
    UINT_PTR /*uIdSubclass*/,
    DWORD_PTR /*dwRefData*/
    );

static LRESULT CALLBACK InstallFolderSubclassProc(
    HWND hWnd,
    UINT uMsg,
    WPARAM wParam,
    LPARAM lParam,
    UINT_PTR /*uIdSubclass*/,
    DWORD_PTR /*dwRefData*/
    );

class CJingZeroBAFunctions : public CBalBaseBAFunctions
{
private:
    HWND m_hLicenseNextBtn;
    HWND m_hLocationNextBtn;
    HWND m_hEulaCheckbox;
    HWND m_hInstallFolderEdit;
    HWND m_hDiskSpaceLabel;
    HWND m_hPathInfoLabel;
    HWND m_hPathErrorLabel;

public:
    CJingZeroBAFunctions(HMODULE hModule) :
        CBalBaseBAFunctions(hModule),
        m_hLicenseNextBtn(NULL),
        m_hLocationNextBtn(NULL),
        m_hEulaCheckbox(NULL),
        m_hInstallFolderEdit(NULL),
        m_hDiskSpaceLabel(NULL),
        m_hPathInfoLabel(NULL),
        m_hPathErrorLabel(NULL)
    {
    }

    virtual ~CJingZeroBAFunctions()
    {
    }

    virtual STDMETHODIMP OnDestroy(
        __in BOOL fReload
        )
    {
        return CBalBaseBAFunctions::OnDestroy(fReload);
    }

    virtual STDMETHODIMP OnShutdown(
        __inout BOOTSTRAPPER_SHUTDOWN_ACTION* pAction
        )
    {
        return CBalBaseBAFunctions::OnShutdown(pAction);
    }

    virtual STDMETHODIMP WndProc(
        __in HWND hWnd,
        __in UINT uMsg,
        __in WPARAM wParam,
        __in LPARAM lParam,
        __inout BOOL* pfProcessed,
        __inout LRESULT* plResult
        )
    {
        if (uMsg == WM_ERASEBKGND)
        {
            if (pfProcessed) *pfProcessed = TRUE;
            if (plResult) *plResult = 1;
            return S_OK;
        }
        return CBalBaseBAFunctions::WndProc(hWnd, uMsg, wParam, lParam, pfProcessed, plResult);
    }

    virtual STDMETHODIMP OnThemeLoaded(
        __in HWND hWnd
        )
    {
        LoadEmbeddedAssets();
        if (m_pEngine)
        {
            WCHAR wzLog[256] = { 0 };
            StringCchPrintfW(wzLog, 256, L"JINGZERO_BAF: OnThemeLoaded hWnd=%p", hWnd);
            m_pEngine->Log(BOOTSTRAPPER_LOG_LEVEL_STANDARD, wzLog);
            m_pEngine->SetVariableNumeric(L"EulaAccepted", 0);
        }
        ValidateInstallPath();
        return CBalBaseBAFunctions::OnThemeLoaded(hWnd);
    }

    virtual STDMETHODIMP OnThemeControlLoading(
        __in LPCWSTR wzName,
        __inout BOOL* pfProcessed,
        __inout WORD* pwId,
        __inout DWORD* pdwAutomaticBehaviorType
        )
    {
        return CBalBaseBAFunctions::OnThemeControlLoading(wzName, pfProcessed, pwId, pdwAutomaticBehaviorType);
    }

    void SyncLicenseNextButton()
    {
        BOOL accepted = FALSE;
        if (m_hEulaCheckbox)
        {
            accepted = (::SendMessageW(m_hEulaCheckbox, BM_GETCHECK, 0, 0) == BST_CHECKED);
        }
        if (m_pEngine)
        {
            m_pEngine->SetVariableNumeric(L"EulaAccepted", accepted ? 1 : 0);
        }
        if (m_hLicenseNextBtn)
        {
            ::EnableWindow(m_hLicenseNextBtn, accepted);
            ::InvalidateRect(m_hLicenseNextBtn, NULL, TRUE);
        }
    }

    void ValidateInstallPath()
    {
        WCHAR wzRaw[MAX_PATH] = { 0 };
        if (m_hInstallFolderEdit)
        {
            ::GetWindowTextW(m_hInstallFolderEdit, wzRaw, MAX_PATH);
        }
        if (wzRaw[0] == L'\0' && m_pEngine)
        {
            SIZE_T cch = MAX_PATH;
            m_pEngine->GetVariableString(L"InstallFolder", wzRaw, &cch);
        }

        // Trim leading/trailing whitespace
        LPCWSTR pStart = wzRaw;
        while (*pStart == L' ' || *pStart == L'\t') ++pStart;
        WCHAR wzPath[MAX_PATH] = { 0 };
        StringCchCopyW(wzPath, MAX_PATH, pStart);
        int len = lstrlenW(wzPath);
        while (len > 0 && (wzPath[len - 1] == L' ' || wzPath[len - 1] == L'\t'))
        {
            wzPath[--len] = L'\0';
        }

        BOOL bValid = TRUE;
        WCHAR wzError[256] = { 0 };
        WCHAR wzInfo[256] = { 0 };

        // 1. Bos veya eksik yol kontrolu
        if (len < 3)
        {
            bValid = FALSE;
            StringCchCopyW(wzError, 256, L"⚠ Lütfen geçerli bir kurulum klasörü yolu girin.");
        }
        // 2. Uzunluk siniri (MAX_PATH guvenligi)
        else if (len > 220)
        {
            bValid = FALSE;
            StringCchCopyW(wzError, 256, L"⚠ Kurulum yolu çok uzun (en fazla 220 karakter olmalıdır).");
        }
        // 3. Tam surucu yolu kontrolu (ornek: C:\...)
        else if (!(iswalpha(wzPath[0]) && wzPath[1] == L':' && (wzPath[2] == L'\\' || wzPath[2] == L'/')))
        {
            bValid = FALSE;
            StringCchCopyW(wzError, 256, L"⚠ Kurulum yolu bir sürücü harfi ile başlamalıdır (örn: C:\\).");
        }
        else if (len == 3)
        {
            bValid = FALSE;
            StringCchCopyW(wzError, 256, L"⚠ Doğrudan sürücü köküne kurulamaz; lütfen bir alt klasör seçin.");
        }
        else
        {
            // 4. Karakter ve klasor segment dogrulamasi
            for (int i = 3; i < len; ++i)
            {
                WCHAR ch = wzPath[i];
                if (ch < 32 || ch == L'<' || ch == L'>' || ch == L'\"' || ch == L'|' || ch == L'?' || ch == L'*' || ch == L':')
                {
                    bValid = FALSE;
                    StringCchCopyW(wzError, 256, L"⚠ Yolda geçersiz karakter bulundu (< > \" | ? * : kullanılamaz).");
                    break;
                }
            }

            if (bValid)
            {
                // Segment bazli kontrol (bos segment, nokta/bosluk sonu, ayrilmis DOS isimleri)
                LPCWSTR pSeg = wzPath + 3;
                while (*pSeg)
                {
                    LPCWSTR pSep = pSeg;
                    while (*pSep && *pSep != L'\\' && *pSep != L'/') ++pSep;
                    size_t segLen = (size_t)(pSep - pSeg);
                    if (segLen == 0)
                    {
                        bValid = FALSE;
                        StringCchCopyW(wzError, 256, L"⚠ Yolda ardışık geçersiz ayırıcı (\\\\) bulunuyor.");
                        break;
                    }
                    if ((segLen == 1 && pSeg[0] == L'.') || (segLen == 2 && pSeg[0] == L'.' && pSeg[1] == L'.'))
                    {
                        bValid = FALSE;
                        StringCchCopyW(wzError, 256, L"⚠ Yolda göreceli dizin ifadesi ('.' veya '..') kullanılamaz.");
                        break;
                    }
                    if (pSeg[segLen - 1] == L' ' || pSeg[segLen - 1] == L'.')
                    {
                        bValid = FALSE;
                        StringCchCopyW(wzError, 256, L"⚠ Klasör adları boşluk veya nokta ile bitemez.");
                        break;
                    }
                    if (IsReservedDosName(pSeg, segLen))
                    {
                        bValid = FALSE;
                        StringCchCopyW(wzError, 256, L"⚠ Yolda Windows ayrılmış sistem adı (CON, PRN, NUL vb.) kullanılamaz.");
                        break;
                    }
                    pSeg = (*pSep) ? (pSep + 1) : pSep;
                }
            }

            // 5. Sistem cekirdek klasor korumasi (C:\Windows)
            if (bValid && IsUnderEnvFolderI(wzPath, L"SystemRoot"))
            {
                bValid = FALSE;
                StringCchCopyW(wzError, 256, L"⚠ Windows sistem klasörünün içine kurulum yapılamaz.");
            }

            // 6. Surucu turu, bos disk alani ve dosya cakismasi / UAC yazma izni kontrolu
            if (bValid)
            {
                WCHAR wzRoot[4] = { wzPath[0], L':', L'\\', L'\0' };
                UINT driveType = ::GetDriveTypeW(wzRoot);
                if (driveType == DRIVE_UNKNOWN || driveType == DRIVE_NO_ROOT_DIR)
                {
                    bValid = FALSE;
                    StringCchCopyW(wzError, 256, L"⚠ Hedef sürücü bulunamadı veya kullanıma hazır değil.");
                }
                else if (driveType == DRIVE_CDROM)
                {
                    bValid = FALSE;
                    StringCchCopyW(wzError, 256, L"⚠ Salt okunur optik sürücüye (CD/DVD) kurulum yapılamaz.");
                }
                else
                {
                    ULARGE_INTEGER freeBytesAvailable = { 0 }, totalBytes = { 0 }, totalFree = { 0 };
                    if (::GetDiskFreeSpaceExW(wzRoot, &freeBytesAvailable, &totalBytes, &totalFree))
                    {
                        double freeMB = (double)freeBytesAvailable.QuadPart / (1024.0 * 1024.0);
                        double freeGB = freeMB / 1024.0;
                        WCHAR wzDiskText[128] = { 0 };
                        if (freeGB >= 1.0)
                            StringCchPrintfW(wzDiskText, 128, L"• Gerekli Boş Disk Alanı: ~450 MB (Kullanılabilir: %.1f GB)", freeGB);
                        else
                            StringCchPrintfW(wzDiskText, 128, L"• Gerekli Boş Disk Alanı: ~450 MB (Kullanılabilir: %.0f MB)", freeMB);

                        UpdateLabelTextClean(m_hDiskSpaceLabel, wzDiskText);

                        ULONGLONG minBytes = 450ULL * 1024ULL * 1024ULL;
                        if (freeBytesAvailable.QuadPart < minBytes)
                        {
                            bValid = FALSE;
                            StringCchCopyW(wzError, 256, L"⚠ Seçilen sürücüde yeterli boş disk alanı yok (en az 450 MB gerekli).");
                        }
                    }
                    else
                    {
                        bValid = FALSE;
                        StringCchCopyW(wzError, 256, L"⚠ Hedef sürücü disk alanı bilgisi okunamadı.");
                    }
                }
            }

            // 7. Hedef dosya/klasor & UAC/yazma yetkisi kontrolu
            if (bValid)
            {
                WCHAR wzProbeDir[MAX_PATH] = { 0 };
                StringCchCopyW(wzProbeDir, MAX_PATH, wzPath);
                // Trailing slash temizle
                int pLen = lstrlenW(wzProbeDir);
                while (pLen > 3 && (wzProbeDir[pLen - 1] == L'\\' || wzProbeDir[pLen - 1] == L'/'))
                {
                    wzProbeDir[--pLen] = L'\0';
                }

                // En yakin var olan ust dizini bul
                BOOL bTargetIsFile = FALSE;
                DWORD attrs = ::GetFileAttributesW(wzProbeDir);
                if (attrs != INVALID_FILE_ATTRIBUTES && !(attrs & FILE_ATTRIBUTE_DIRECTORY))
                {
                    bTargetIsFile = TRUE;
                }
                else
                {
                    while (attrs == INVALID_FILE_ATTRIBUTES && lstrlenW(wzProbeDir) > 3)
                    {
                        WCHAR* pLast = wcsrchr(wzProbeDir, L'\\');
                        if (!pLast) pLast = wcsrchr(wzProbeDir, L'/');
                        if (!pLast || pLast <= wzProbeDir + 2)
                        {
                            wzProbeDir[3] = L'\0';
                            attrs = ::GetFileAttributesW(wzProbeDir);
                            break;
                        }
                        *pLast = L'\0';
                        attrs = ::GetFileAttributesW(wzProbeDir);
                    }
                }

                if (bTargetIsFile)
                {
                    bValid = FALSE;
                    StringCchCopyW(wzError, 256, L"⚠ Bu konumda aynı ada sahip bir dosya zaten var.");
                }
                else
                {
                    BOOL fElevated = IsProcessElevated();
                    BOOL fProtectedPF = IsUnderEnvFolderI(wzPath, L"ProgramFiles") ||
                                        IsUnderEnvFolderI(wzPath, L"ProgramFiles(x86)") ||
                                        IsUnderEnvFolderI(wzPath, L"ProgramW6432");

                    if (fElevated)
                    {
                        DWORD dwErr = ERROR_SUCCESS;
                        if (attrs != INVALID_FILE_ATTRIBUTES && (attrs & FILE_ATTRIBUTE_DIRECTORY) && !TestDirectoryWritable(wzProbeDir, &dwErr))
                        {
                            bValid = FALSE;
                            StringCchCopyW(wzError, 256, L"⚠ Hedef sürücü veya dizin salt okunur / yazmaya kapalı.");
                        }
                        else
                        {
                            StringCchCopyW(wzInfo, 256, L"✓ Yönetici (UAC) yetkisi aktif — hedef konuma yazılabilir.");
                        }
                    }
                    else if (fProtectedPF)
                    {
                        // Burn UAC yukseltmesini kurulum baslatildiginda otomatik yapar
                        StringCchCopyW(wzInfo, 256, L"🔒 Sistem dizini seçildi: Kurulum sırasında Yönetici (UAC) izni istenecektir.");
                    }
                    else
                    {
                        DWORD dwErr = ERROR_SUCCESS;
                        if (attrs != INVALID_FILE_ATTRIBUTES && (attrs & FILE_ATTRIBUTE_DIRECTORY) && !TestDirectoryWritable(wzProbeDir, &dwErr))
                        {
                            if (dwErr == ERROR_WRITE_PROTECT)
                            {
                                bValid = FALSE;
                                StringCchCopyW(wzError, 256, L"⚠ Hedef medya yazma korumalı (salt okunur).");
                            }
                            else if (dwErr == ERROR_ACCESS_DENIED)
                            {
                                // Korunan ozel bir klasor olabilir -> UAC uyarisi ver
                                StringCchCopyW(wzInfo, 256, L"🔒 Bu dizin için kurulum sırasında Yönetici (UAC) izni gerekecektir.");
                            }
                            else
                            {
                                bValid = FALSE;
                                StringCchCopyW(wzError, 256, L"⚠ Hedef klasöre yazma erişimi doğrulanamadı.");
                            }
                        }
                        else
                        {
                            StringCchCopyW(wzInfo, 256, L"✓ Seçilen dizin yazılabilir (ek UAC izni gerekmez).");
                        }
                    }
                }
            }
        }

        if (m_pEngine)
        {
            m_pEngine->SetVariableNumeric(L"LocationValid", bValid ? 1 : 0);
        }
        UpdateLabelTextClean(m_hPathInfoLabel, bValid ? wzInfo : L"");
        UpdateLabelTextClean(m_hPathErrorLabel, bValid ? L"" : wzError);

        if (m_hLocationNextBtn)
        {
            ::EnableWindow(m_hLocationNextBtn, bValid);
            ::InvalidateRect(m_hLocationNextBtn, NULL, TRUE);
        }
    }

    virtual STDMETHODIMP OnThemeControlLoaded(
        __in LPCWSTR wzName,
        __in WORD /*wId*/,
        __in HWND hWnd,
        __inout BOOL* pfProcessed
        )
    {
        if (wzName && hWnd)
        {
            if (0 == lstrcmpW(wzName, L"LanguageCombo"))
            {
                static const LPCWSTR rgLanguages[] = {
                    L"English (Global - Default)",
                    L"T\x00FCrk\x00E7e (T\x00FCrkiye)",
                    L"\xD55C\xAD6D\xC5B4 (Korea)",
                    L"Polski (Polska)",
                    L"Deutsch (Deutschland)",
                    L"Espa\x00F1ol (Espa\x00F1a / Latinoam\x00E9rica)",
                    L"Fran\x00E7ais (France)",
                    L"Portugu\x00EAs (Brasil)",
                    L"\x0420\x0443\x0441\x0441\x043A\x0438\x0439 (\x0420\x043E\x0441\x0441\x0438\x044F)",
                    L"\x65E5\x672C\x8A9E (\x65E5\x672C)",
                    L"\x7B80\x4F53\x4E2D\x6587 (\x4E2D\x56FD)"
                };
                for (int i = 0; i < (int)(sizeof(rgLanguages) / sizeof(rgLanguages[0])); ++i)
                {
                    ::SendMessageW(hWnd, CB_ADDSTRING, 0, reinterpret_cast<LPARAM>(rgLanguages[i]));
                }
                ::SendMessageW(hWnd, CB_SETCURSEL, 0, 0);
                if (pfProcessed) *pfProcessed = TRUE;
            }
            else if (IsCheckboxControlName(wzName))
            {
                BOOL isEula = (0 == lstrcmpW(wzName, L"EulaAcceptCheckbox"));
                ::SetWindowTheme(hWnd, L"", L"");
                ::SetWindowSubclass(hWnd, CheckboxSubclassProc, 1, isEula ? 1 : 0);
                if (isEula)
                {
                    m_hEulaCheckbox = hWnd;
                    ::SendMessageW(hWnd, BM_SETCHECK, BST_UNCHECKED, 0);
                    SyncLicenseNextButton();
                }
                if (pfProcessed) *pfProcessed = TRUE;
            }
            else if (0 == lstrcmpW(wzName, L"LicenseNextButton"))
            {
                m_hLicenseNextBtn = hWnd;
                ::SetWindowSubclass(hWnd, NextButtonSubclassProc, 3, 1);
                SyncLicenseNextButton();
            }
            else if (0 == lstrcmpW(wzName, L"LocationNextButton"))
            {
                m_hLocationNextBtn = hWnd;
                ::SetWindowSubclass(hWnd, NextButtonSubclassProc, 3, 2);
            }
            else if (0 == lstrcmpW(wzName, L"InstallFolder"))
            {
                m_hInstallFolderEdit = hWnd;
                ::SetWindowSubclass(hWnd, InstallFolderSubclassProc, 2, 0);
                ValidateInstallPath();
            }
            else if (0 == lstrcmpW(wzName, L"DiskSpaceLabel"))
            {
                m_hDiskSpaceLabel = hWnd;
                ValidateInstallPath();
            }
            else if (0 == lstrcmpW(wzName, L"PathInfoLabel"))
            {
                m_hPathInfoLabel = hWnd;
                ValidateInstallPath();
            }
            else if (0 == lstrcmpW(wzName, L"PathErrorLabel"))
            {
                m_hPathErrorLabel = hWnd;
                ValidateInstallPath();
            }
            else if (0 == lstrcmpW(wzName, L"EulaRichedit"))
            {
                // EM_SETBKGNDCOLOR = WM_USER + 67 (0x0443): Set dark bronze background matching our theme
                ::SendMessageW(hWnd, 0x0443, 0, (LPARAM)RGB(56, 34, 26));
                if (pfProcessed) *pfProcessed = TRUE;
            }
        }
        return S_OK;
    }

    virtual STDMETHODIMP OnThemeControlWmCommand(
        __in WPARAM wParam,
        __in LPCWSTR wzName,
        __in WORD /*wId*/,
        __in HWND hWnd,
        __inout BOOL* /*pfProcessed*/,
        __inout LRESULT* /*plResult*/
        )
    {
        if (wzName && hWnd)
        {
            if (0 == lstrcmpW(wzName, L"LanguageCombo") && HIWORD(wParam) == CBN_SELCHANGE)
            {
                LRESULT idx = ::SendMessageW(hWnd, CB_GETCURSEL, 0, 0);
                if (idx != CB_ERR && m_pEngine)
                {
                    WCHAR wzLang[128] = { 0 };
                    ::SendMessageW(hWnd, CB_GETLBTEXT, idx, reinterpret_cast<LPARAM>(wzLang));
                    m_pEngine->SetVariableString(L"SelectedLanguage", wzLang, FALSE);
                }
            }
            else if (0 == lstrcmpW(wzName, L"EulaAcceptCheckbox"))
            {
                SyncLicenseNextButton();
            }
            else if (0 == lstrcmpW(wzName, L"InstallFolder") && (HIWORD(wParam) == EN_CHANGE || HIWORD(wParam) == EN_UPDATE))
            {
                ValidateInstallPath();
            }
        }
        return S_OK;
    }
};

static void NotifyEulaCheckboxChanged()
{
    if (g_pBAFunctions)
    {
        g_pBAFunctions->SyncLicenseNextButton();
    }
}

static LRESULT CALLBACK NextButtonSubclassProc(
    HWND hWnd,
    UINT uMsg,
    WPARAM wParam,
    LPARAM lParam,
    UINT_PTR /*uIdSubclass*/,
    DWORD_PTR dwRefData
    )
{
    if (uMsg == WM_SHOWWINDOW && wParam == TRUE)
    {
        if (dwRefData == 1)
            ::PostMessageW(hWnd, WM_JZL_SYNC_LICENSE, 0, 0);
        else if (dwRefData == 2)
            ::PostMessageW(hWnd, WM_JZL_VALIDATE_PATH, 0, 0);
    }
    else if (uMsg == WM_JZL_SYNC_LICENSE)
    {
        if (g_pBAFunctions) g_pBAFunctions->SyncLicenseNextButton();
        return 0;
    }
    else if (uMsg == WM_JZL_VALIDATE_PATH)
    {
        if (g_pBAFunctions) g_pBAFunctions->ValidateInstallPath();
        return 0;
    }
    else if (uMsg == WM_ENABLE)
    {
        LRESULT lres = ::DefSubclassProc(hWnd, uMsg, wParam, lParam);
        ::InvalidateRect(hWnd, NULL, TRUE);
        return lres;
    }
    else if (uMsg == WM_PAINT && !::IsWindowEnabled(hWnd))
    {
        PAINTSTRUCT ps;
        HDC hdc = ::BeginPaint(hWnd, &ps);
        RECT rc;
        ::GetClientRect(hWnd, &rc);
        int w = rc.right - rc.left;
        int h = rc.bottom - rc.top;

        HDC hdcMem = ::CreateCompatibleDC(hdc);
        HBITMAP hbmMem = ::CreateCompatibleBitmap(hdc, w, h);
        HBITMAP hbmOld = (HBITMAP)::SelectObject(hdcMem, hbmMem);

        if (g_hdcBtnDisabled)
        {
            ::BitBlt(hdcMem, 0, 0, w, h, g_hdcBtnDisabled, 0, 0, SRCCOPY);
        }
        else
        {
            HBRUSH hBrush = ::CreateSolidBrush(RGB(53, 48, 42));
            ::FillRect(hdcMem, &rc, hBrush);
            ::DeleteObject(hBrush);
            HBRUSH hBorder = ::CreateSolidBrush(RGB(74, 67, 56));
            ::FrameRect(hdcMem, &rc, hBorder);
            ::DeleteObject(hBorder);
        }

        WCHAR wzText[128] = { 0 };
        ::GetWindowTextW(hWnd, wzText, 128);
        if (!g_hCheckboxFont)
        {
            g_hCheckboxFont = ::CreateFontW(-16, 0, 0, 0, FW_NORMAL, FALSE, FALSE, FALSE,
                DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY,
                DEFAULT_PITCH | FF_DONTCARE, L"Concert One");
        }
        HFONT hOldFont = (HFONT)::SelectObject(hdcMem, g_hCheckboxFont);
        ::SetBkMode(hdcMem, TRANSPARENT);
        ::SetTextColor(hdcMem, RGB(155, 148, 138));
        ::DrawTextW(hdcMem, wzText, -1, &rc, DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_NOPREFIX);
        ::SelectObject(hdcMem, hOldFont);

        ::BitBlt(hdc, 0, 0, w, h, hdcMem, 0, 0, SRCCOPY);
        ::SelectObject(hdcMem, hbmOld);
        ::DeleteObject(hbmMem);
        ::DeleteDC(hdcMem);

        ::EndPaint(hWnd, &ps);
        return 0;
    }
    return ::DefSubclassProc(hWnd, uMsg, wParam, lParam);
}

static LRESULT CALLBACK InstallFolderSubclassProc(
    HWND hWnd,
    UINT uMsg,
    WPARAM wParam,
    LPARAM lParam,
    UINT_PTR /*uIdSubclass*/,
    DWORD_PTR /*dwRefData*/
    )
{
    if (uMsg == WM_JZL_VALIDATE_PATH)
    {
        if (g_pBAFunctions) g_pBAFunctions->ValidateInstallPath();
        return 0;
    }
    LRESULT lres = ::DefSubclassProc(hWnd, uMsg, wParam, lParam);
    if ((uMsg == WM_SHOWWINDOW && wParam == TRUE) ||
        uMsg == WM_SETTEXT ||
        uMsg == WM_CHAR ||
        uMsg == WM_KEYUP ||
        uMsg == WM_PASTE ||
        uMsg == WM_CUT ||
        uMsg == WM_CLEAR)
    {
        ::PostMessageW(hWnd, WM_JZL_VALIDATE_PATH, 0, 0);
    }
    return lres;
}

extern "C" __declspec(dllexport) HRESULT WINAPI BAFunctionsCreate(
    const BA_FUNCTIONS_CREATE_ARGS* pArgs,
    BA_FUNCTIONS_CREATE_RESULTS* pResults
    )
{
    LoadEmbeddedAssets();

    g_pBAFunctions = new CJingZeroBAFunctions(g_hModule);
    if (!g_pBAFunctions)
    {
        return E_OUTOFMEMORY;
    }

    if (pArgs && pArgs->pEngine && pArgs->pCommand)
    {
        g_pBAFunctions->OnCreate(pArgs->pEngine, pArgs->pCommand);
    }

    if (pResults)
    {
        pResults->pfnBAFunctionsProc = BalBaseBAFunctionsProc;
        pResults->pvBAFunctionsProcContext = g_pBAFunctions;
    }
    return S_OK;
}

extern "C" __declspec(dllexport) void WINAPI BAFunctionsDestroy(
    const BA_FUNCTIONS_DESTROY_ARGS* /*pArgs*/,
    BA_FUNCTIONS_DESTROY_RESULTS* /*pResults*/
    )
{
    if (g_pBAFunctions)
    {
        g_pBAFunctions->Release();
        g_pBAFunctions = NULL;
    }
    if (g_hdcBtnDisabled)
    {
        if (g_hbmBtnDisabledOld)
        {
            ::SelectObject(g_hdcBtnDisabled, g_hbmBtnDisabledOld);
            g_hbmBtnDisabledOld = NULL;
        }
        ::DeleteDC(g_hdcBtnDisabled);
        g_hdcBtnDisabled = NULL;
    }
    if (g_hBtnDisabledBmp)
    {
        ::DeleteObject(g_hBtnDisabledBmp);
        g_hBtnDisabledBmp = NULL;
    }
    if (g_hdcBg)
    {
        if (g_hbmBgOld)
        {
            ::SelectObject(g_hdcBg, g_hbmBgOld);
            g_hbmBgOld = NULL;
        }
        ::DeleteDC(g_hdcBg);
        g_hdcBg = NULL;
    }
    if (g_hBgBitmap)
    {
        ::DeleteObject(g_hBgBitmap);
        g_hBgBitmap = NULL;
    }
    if (g_hPanelBrush)
    {
        ::DeleteObject(g_hPanelBrush);
        g_hPanelBrush = NULL;
    }
    if (g_hCheckboxFont)
    {
        ::DeleteObject(g_hCheckboxFont);
        g_hCheckboxFont = NULL;
    }
    if (g_gdiplusToken)
    {
        Gdiplus::GdiplusShutdown(g_gdiplusToken);
        g_gdiplusToken = 0;
    }
}

BOOL APIENTRY DllMain(HMODULE hModule, DWORD ul_reason_for_call, LPVOID /*lpReserved*/)
{
    if (ul_reason_for_call == DLL_PROCESS_ATTACH)
    {
        g_hModule = hModule;
        ::DisableThreadLibraryCalls(hModule);
        LoadEmbeddedAssets();
    }
    return TRUE;
}
