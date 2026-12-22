; Installateur de Cirrova, pour l'utilisateur courant (%LOCALAPPDATA%\Programs\Cirrova) : les mises à jour
; suivantes se font sans demande d'administrateur.
;   makensis -DVERSION=0.4.0 -DEXE=chemin\Cirrova.exe -DSORTIE=Cirrova-Installateur-0.4.0.exe cirrova.nsi
; Options : /S sans fenêtre ; /S /MAJ mise à jour lancée par l'appli (attend sa fin, puis la relance).
Unicode true
; L'exe est déjà compressé : lzma ne gagnerait que 1 Mo et prendrait dix fois plus de temps.
SetCompressor zlib
!include MUI2.nsh
!include LogicLib.nsh
!include FileFunc.nsh
!include WinVer.nsh
!include x64.nsh

!define CLE "Software\Microsoft\Windows\CurrentVersion\Uninstall\Cirrova"

Name "Cirrova"
OutFile "${SORTIE}"
InstallDir "$LOCALAPPDATA\Programs\Cirrova"
RequestExecutionLevel user
BrandingText "Cirrova ${VERSION}"
VIProductVersion "${VERSION}.0"
VIAddVersionKey ProductName "Cirrova"
VIAddVersionKey FileDescription "Installateur de Cirrova"
VIAddVersionKey FileVersion "${VERSION}"
VIAddVersionKey ProductVersion "${VERSION}"
VIAddVersionKey LegalCopyright "Cirrova"

Var Maj
Var Admin

!define MUI_ICON "../source/app.ico"
!define MUI_UNICON "../source/app.ico"
!define MUI_ABORTWARNING
!define MUI_WELCOMEPAGE_TEXT "$(TexteAccueil)"
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN "$INSTDIR\Cirrova.exe"
!define MUI_FINISHPAGE_SHOWREADME
!define MUI_FINISHPAGE_SHOWREADME_NOTCHECKED
!define MUI_FINISHPAGE_SHOWREADME_TEXT "$(TexteBureau)"
!define MUI_FINISHPAGE_SHOWREADME_FUNCTION RaccourciBureau
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "French"
!insertmacro MUI_LANGUAGE "English"

LangString TexteAccueil ${LANG_FRENCH} "Cirrova affiche tes clouds compatibles S3 comme des lecteurs dans « Ce PC ».$\r$\n$\r$\nTes lecteurs, tes clés et ton cache sont conservés si Cirrova est déjà installé.$\r$\n$\r$\nWindows peut demander une autorisation, une seule fois, pour installer le pilote WinFsp ou retirer une ancienne version."
LangString TexteAccueil ${LANG_ENGLISH} "Cirrova shows your S3-compatible clouds as drives in This PC.$\r$\n$\r$\nYour drives, keys and cache are kept if Cirrova is already installed.$\r$\n$\r$\nWindows may ask for permission once, to install the WinFsp driver or remove an older version."
LangString TexteBureau ${LANG_FRENCH} "Créer un raccourci sur le Bureau"
LangString TexteBureau ${LANG_ENGLISH} "Create a desktop shortcut"
LangString Incompatible ${LANG_FRENCH} "Cirrova demande Windows 10 ou 11 en 64 bits."
LangString Incompatible ${LANG_ENGLISH} "Cirrova requires 64-bit Windows 10 or 11."
LangString Lance ${LANG_FRENCH} "Cirrova est encore ouvert.$\r$\n$\r$\nClic droit sur son icône près de l'horloge > Quitter, puis clique sur Réessayer."
LangString Lance ${LANG_ENGLISH} "Cirrova is still running.$\r$\n$\r$\nRight-click its icon near the clock and quit, then click Retry."
LangString Remplacer ${LANG_FRENCH} "Impossible de remplacer Cirrova.exe. Redémarre le PC, puis relance l'installation."
LangString Remplacer ${LANG_ENGLISH} "Cirrova.exe could not be replaced. Restart the PC and run this installer again."
LangString SansPilote ${LANG_FRENCH} "Le pilote WinFsp n'a pas été installé. Cirrova proposera de l'installer à son premier lancement."
LangString SansPilote ${LANG_ENGLISH} "The WinFsp driver was not installed. Cirrova will offer to install it when it first starts."
LangString Effacer ${LANG_FRENCH} "Effacer aussi tes réglages, tes clés et le cache sur ce PC ?$\r$\n$\r$\nTes fichiers dans le cloud ne sont pas touchés. Réponds Non si tu comptes réinstaller Cirrova."
LangString Effacer ${LANG_ENGLISH} "Also delete your settings, keys and cache on this PC?$\r$\n$\r$\nYour cloud files are not affected. Answer No if you plan to reinstall Cirrova."
LangString NonEnvoyes ${LANG_FRENCH} "Des fichiers n'ont pas encore été envoyés dans le cloud. Tes réglages, tes clés et le cache sont donc conservés."
LangString NonEnvoyes ${LANG_ENGLISH} "Some files have not been uploaded yet, so your settings, keys and cache were kept."

; Ferme l'appli proprement (elle démonte ses lecteurs) et attend sa fin. $R0 = 1 si elle tourne encore.
!macro FERMER un
Function ${un}FermerAppli
  StrCpy $R2 0
  recommencer:
  StrCpy $R1 0
  ${Do}
    ; 0x100000 = SYNCHRONIZE. Le verrou n'existe que si l'appli tourne.
    System::Call 'kernel32::OpenMutexW(i 0x100000, i 0, w "Cirrova-instance-unique") p .r0'
    ${If} $0 P= 0
      StrCpy $R0 0
      Return
    ${EndIf}
    System::Call 'kernel32::CloseHandle(p r0)'
    ${If} $R2 = 0
      StrCpy $R2 1
      ; 2 = EVENT_MODIFY_STATE. Les versions avant la 0.4 n'ont pas cet événement.
      System::Call 'kernel32::OpenEventW(i 2, i 0, w "Cirrova-demande-quitter") p .r0'
      ${If} $0 P<> 0
        System::Call 'kernel32::SetEvent(p r0)'
        System::Call 'kernel32::CloseHandle(p r0)'
      ${Else}
        ${If} $Maj <> 1
          StrCpy $R1 1000
        ${EndIf}
      ${EndIf}
    ${EndIf}
    ${If} $R1 >= 240
      ${Break}
    ${EndIf}
    Sleep 500
    IntOp $R1 $R1 + 1
  ${Loop}
  MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "$(Lance)" /SD IDCANCEL IDRETRY reessayer
  StrCpy $R0 1
  Return
  reessayer:
  StrCpy $R2 0
  Goto recommencer
FunctionEnd
!macroend
!insertmacro FERMER ""
!insertmacro FERMER "un."

Function .onInit
  ${GetParameters} $0
  ClearErrors
  ${GetOptions} $0 "/MAJ" $1
  StrCpy $Maj 1
  ${If} ${Errors}
    StrCpy $Maj 0
  ${EndIf}
  ${IfNot} ${AtLeastWin10}
  ${OrIfNot} ${RunningX64}
    MessageBox MB_OK|MB_ICONSTOP "$(Incompatible)" /SD IDOK
    SetErrorLevel 2
    Quit
  ${EndIf}
FunctionEnd

Function RaccourciBureau
  CreateShortcut "$DESKTOP\Cirrova.lnk" "$INSTDIR\Cirrova.exe"
FunctionEnd

Section "Cirrova"
  Call FermerAppli
  ${If} $R0 = 1
    SetErrorLevel 3
    Abort "$(Lance)"
  ${EndIf}

  ; La nouvelle version est posée à côté, puis échangée par renommage : jamais d'exe à moitié écrit.
  ; Une ancienne copie encore ouverte (fenêtre « Anciennes versions ») peut être renommée, pas écrasée.
  SetOutPath "$INSTDIR"
  Delete "$INSTDIR\Cirrova.ancien*.exe"
  File "/oname=Cirrova.nouveau.exe" "${EXE}"
  File "LICENCES-TIERS.txt"
  ${If} ${FileExists} "$INSTDIR\Cirrova.exe"
    System::Call 'kernel32::GetTickCount() i .r9'
    StrCpy $R1 0
    ${Do}
      ClearErrors
      Rename "$INSTDIR\Cirrova.exe" "$INSTDIR\Cirrova.ancien$9.exe"
      ${IfNot} ${Errors}
        ${Break}
      ${EndIf}
      IntOp $R1 $R1 + 1
      ${If} $R1 > 30
        Delete "$INSTDIR\Cirrova.nouveau.exe"
        MessageBox MB_OK|MB_ICONSTOP "$(Remplacer)" /SD IDOK
        ${If} $Maj = 1
          Exec '"$INSTDIR\Cirrova.exe"'
        ${EndIf}
        SetErrorLevel 4
        Abort "$(Remplacer)"
      ${EndIf}
      Sleep 1000
    ${Loop}
  ${EndIf}
  ClearErrors
  Rename "$INSTDIR\Cirrova.nouveau.exe" "$INSTDIR\Cirrova.exe"
  ${If} ${Errors}
    ; L'ancienne version reprend sa place.
    ${If} $9 <> 0
      Rename "$INSTDIR\Cirrova.ancien$9.exe" "$INSTDIR\Cirrova.exe"
    ${EndIf}
    ${If} $Maj = 1
      Exec '"$INSTDIR\Cirrova.exe"'
    ${EndIf}
    SetErrorLevel 4
    Abort "$(Remplacer)"
  ${EndIf}
  Delete "$INSTDIR\Cirrova.ancien*.exe"

  CreateShortcut "$SMPROGRAMS\Cirrova.lnk" "$INSTDIR\Cirrova.exe"
  WriteUninstaller "$INSTDIR\Desinstaller.exe"
  WriteRegStr HKCU "${CLE}" "DisplayName" "Cirrova"
  WriteRegStr HKCU "${CLE}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${CLE}" "Publisher" "Cirrova"
  WriteRegStr HKCU "${CLE}" "DisplayIcon" "$INSTDIR\Cirrova.exe"
  WriteRegStr HKCU "${CLE}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${CLE}" "UninstallString" '"$INSTDIR\Desinstaller.exe"'
  WriteRegStr HKCU "${CLE}" "QuietUninstallString" '"$INSTDIR\Desinstaller.exe" /S'
  WriteRegStr HKCU "${CLE}" "URLInfoAbout" "https://github.com/UniversalOverrun/cirrova-windows"
  WriteRegDWORD HKCU "${CLE}" "NoModify" 1
  WriteRegDWORD HKCU "${CLE}" "NoRepair" 1
  ${GetSize} "$INSTDIR" "/S=0K" $0 $1 $2
  WriteRegDWORD HKCU "${CLE}" "EstimatedSize" $0

  ; Droits administrateur seulement si nécessaire : pilote WinFsp absent ou ancienne copie dans Program Files.
  ${IfNot} ${Silent}
    StrCpy $Admin 0
    Call PiloteAbsent
    ${If} $0 = 1
      StrCpy $Admin 1
    ${EndIf}
    ${If} ${FileExists} "$PROGRAMFILES64\Cirrova\Cirrova.exe"
      StrCpy $Admin 1
    ${EndIf}
    ${If} $Admin = 1
      DetailPrint "WinFsp…"
      ClearErrors
      ExecShellWait "runas" "$INSTDIR\Cirrova.exe" "--preparer-admin"
      Call PiloteAbsent
      ${If} $0 = 1
        MessageBox MB_OK|MB_ICONINFORMATION "$(SansPilote)"
      ${EndIf}
    ${EndIf}
  ${EndIf}

  ${If} $Maj = 1
    Exec '"$INSTDIR\Cirrova.exe"'
  ${EndIf}
SectionEnd

; $0 = 1 si WinFsp n'est pas installé.
Function PiloteAbsent
  SetRegView 32
  ReadRegStr $0 HKLM "SOFTWARE\WinFsp" "InstallDir"
  SetRegView lastused
  ${If} $0 == ""
    SetRegView 64
    ReadRegStr $0 HKLM "SOFTWARE\WinFsp" "InstallDir"
    SetRegView lastused
  ${EndIf}
  ${If} $0 == ""
    StrCpy $0 1
  ${Else}
    StrCpy $0 0
  ${EndIf}
FunctionEnd

Section Uninstall
  StrCpy $Maj 0
  Call un.FermerAppli
  ${If} $R0 = 1
    SetErrorLevel 3
    Abort "$(Lance)"
  ${EndIf}
  StrCpy $1 ""
  MessageBox MB_YESNO|MB_ICONQUESTION|MB_DEFBUTTON2 "$(Effacer)" /SD IDNO IDNO garder
  StrCpy $1 " effacer"
  garder:
  ExecWait '"$INSTDIR\Cirrova.exe" --desinstaller$1' $0
  ${If} $0 = 3
    MessageBox MB_OK|MB_ICONINFORMATION "$(NonEnvoyes)" /SD IDOK
  ${EndIf}
  Delete "$INSTDIR\Cirrova*.exe"
  Delete "$INSTDIR\LICENCES-TIERS.txt"
  Delete "$INSTDIR\Desinstaller.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\Cirrova.lnk"
  Delete "$DESKTOP\Cirrova.lnk"
  DeleteRegKey HKCU "${CLE}"
SectionEnd
