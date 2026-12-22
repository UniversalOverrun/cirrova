; Installateur de Cirrova, pour l'utilisateur courant : les mises à jour suivantes se font sans demande
; d'administrateur. Dossier au choix (par défaut %LOCALAPPDATA%\Programs\Cirrova), sauf un dossier protégé par
; Windows ou un lecteur réseau.
;   makensis -DVERSION=0.4.0 -DEXE=chemin\Cirrova.exe -DSORTIE=Cirrova-Installateur-0.4.0.exe cirrova.nsi
; Options : /BUREAU=1 ou 0, /MENU=1 ou 0 (raccourcis), /D=dossier (en dernier, sans guillemets) ; /S sans fenêtre ; /S /MAJ mise à jour lancée par l'appli (attend sa fin, puis la relance).
Unicode true
; L'exe est déjà compressé : lzma ne gagnerait que 1 Mo et prendrait dix fois plus de temps.
SetCompressor zlib
!include MUI2.nsh
!include LogicLib.nsh
!include FileFunc.nsh
!include WinVer.nsh
!include x64.nsh
!include Sections.nsh

!define CLE "Software\Microsoft\Windows\CurrentVersion\Uninstall\Cirrova"

Name "Cirrova"
OutFile "${SORTIE}"
InstallDir "$LOCALAPPDATA\Programs\Cirrova"
; Une réinstallation ou une mise à jour reprend le dossier choisi la première fois.
InstallDirRegKey HKCU "${CLE}" "InstallLocation"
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
Var DossierAvant   ; dossier de l'installation existante, vide sinon

!define MUI_ICON "../source/app.ico"
!define MUI_UNICON "../source/app.ico"
!define MUI_ABORTWARNING
!define MUI_WELCOMEPAGE_TEXT "$(TexteAccueil)"
!insertmacro MUI_PAGE_WELCOME
!define MUI_COMPONENTSPAGE_NODESC
!insertmacro MUI_PAGE_COMPONENTS
!define MUI_DIRECTORYPAGE_TEXT_TOP "$(TexteDossier)"
!define MUI_PAGE_CUSTOMFUNCTION_LEAVE QuitterPageDossier
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN "$INSTDIR\Cirrova.exe"
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "French"
!insertmacro MUI_LANGUAGE "English"

LangString TexteAccueil ${LANG_FRENCH} "Cirrova affiche tes clouds compatibles S3 comme des lecteurs dans « Ce PC ».$\r$\n$\r$\nTes lecteurs, tes clés et ton cache sont conservés si Cirrova est déjà installé.$\r$\n$\r$\nWindows peut demander une autorisation, une seule fois, pour installer le pilote WinFsp ou retirer une ancienne version."
LangString TexteAccueil ${LANG_ENGLISH} "Cirrova shows your S3-compatible clouds as drives in This PC.$\r$\n$\r$\nYour drives, keys and cache are kept if Cirrova is already installed.$\r$\n$\r$\nWindows may ask for permission once, to install the WinFsp driver or remove an older version."
LangString NomMenu ${LANG_FRENCH} "Raccourci dans le menu Démarrer"
LangString NomMenu ${LANG_ENGLISH} "Start menu shortcut"
LangString NomBureau ${LANG_FRENCH} "Raccourci sur le Bureau"
LangString NomBureau ${LANG_ENGLISH} "Desktop shortcut"
LangString TexteDossier ${LANG_FRENCH} "Choisis le dossier d'installation. Les mises à jour automatiques garderont ce dossier et tes raccourcis."
LangString TexteDossier ${LANG_ENGLISH} "Choose the installation folder. Automatic updates will keep this folder and your shortcuts."
LangString DossierProtege ${LANG_FRENCH} "Ce dossier est protégé par Windows : chaque mise à jour de Cirrova demanderait l'administrateur. Choisis un autre dossier, par exemple D:\Cirrova."
LangString DossierProtege ${LANG_ENGLISH} "Windows protects this folder, so every Cirrova update would need an administrator. Choose another folder, for example D:\Cirrova."
LangString DossierReseau ${LANG_FRENCH} "Choisis un dossier sur un disque de ce PC. Un lecteur réseau, un lecteur créé par Cirrova ou une clé USB ne convient pas : il peut être absent au démarrage."
LangString DossierReseau ${LANG_ENGLISH} "Choose a folder on a disk in this PC. A network drive, a Cirrova drive or a USB stick will not work, because it may be missing at startup."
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

; $R0 = 1 si $INSTDIR est le dossier $R1 ou se trouve dedans.
Function DansDossier
  StrCpy $R0 0
  StrLen $R2 $R1
  StrCpy $R3 $INSTDIR $R2
  ${If} $R3 == $R1
    StrCpy $R3 $INSTDIR 1 $R2
    ${If} $R3 == ""
    ${OrIf} $R3 == "\"
      StrCpy $R0 1
    ${EndIf}
  ${EndIf}
FunctionEnd

; $R9 = message si le dossier choisi ne convient pas, vide sinon.
Function VerifierDossier
  StrCpy $R9 ""
  ; 3 = disque fixe. Les lecteurs réseau (4), dont ceux de Cirrova, et les clés USB (2) sont refusés.
  ${GetRoot} "$INSTDIR" $R4
  System::Call 'kernel32::GetDriveTypeW(w "$R4\") i .R5'
  ${If} $R5 <> 3
    StrCpy $R9 "$(DossierReseau)"
    Return
  ${EndIf}
  !macro REFUSER chemin
    StrCpy $R1 "${chemin}"
    Call DansDossier
    ${If} $R0 = 1
      StrCpy $R9 "$(DossierProtege)"
      Return
    ${EndIf}
  !macroend
  !insertmacro REFUSER "$PROGRAMFILES64"
  !insertmacro REFUSER "$PROGRAMFILES32"
  !insertmacro REFUSER "$WINDIR"
  ; Essai d'écriture réel pour les autres dossiers réservés.
  StrCpy $R6 1
  ${If} ${FileExists} "$INSTDIR\*.*"
    StrCpy $R6 0
  ${EndIf}
  ClearErrors
  CreateDirectory "$INSTDIR"
  FileOpen $R5 "$INSTDIR\cirrova-essai.tmp" w
  ${If} ${Errors}
    StrCpy $R9 "$(DossierProtege)"
  ${Else}
    FileClose $R5
    Delete "$INSTDIR\cirrova-essai.tmp"
  ${EndIf}
  ${If} $R6 = 1
    RMDir "$INSTDIR"
  ${EndIf}
FunctionEnd

Function QuitterPageDossier
  Call VerifierDossier
  ${If} $R9 != ""
    MessageBox MB_OK|MB_ICONEXCLAMATION "$R9"
    Abort
  ${EndIf}
FunctionEnd

Section "Cirrova"
  SectionIn RO
  ${If} $Maj = 0
    Call VerifierDossier
    ${If} $R9 != ""
      SetErrorLevel 5
      Abort "$R9"
    ${EndIf}
  ${EndIf}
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

  ; Dossier changé : l'ancienne copie est retirée, seulement ses propres fichiers.
  ${If} $DossierAvant != ""
  ${AndIf} $DossierAvant != $INSTDIR
    Delete "$DossierAvant\Cirrova.exe"
    Delete "$DossierAvant\Cirrova.ancien*.exe"
    Delete "$DossierAvant\LICENCES-TIERS.txt"
    Delete "$DossierAvant\Desinstaller.exe"
    RMDir "$DossierAvant"
    ReadRegStr $0 HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "Cirrova"
    ${If} $0 != ""
      WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "Cirrova" '"$INSTDIR\Cirrova.exe"'
    ${EndIf}
  ${EndIf}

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
SectionEnd

; Mise à jour automatique : les raccourcis restent exactement comme ils sont.
Section "$(NomMenu)" SecMenu
  ${If} $Maj = 0
    CreateShortcut "$SMPROGRAMS\Cirrova.lnk" "$INSTDIR\Cirrova.exe"
  ${EndIf}
SectionEnd

Section "$(NomBureau)" SecBureau
  ${If} $Maj = 0
    CreateShortcut "$DESKTOP\Cirrova.lnk" "$INSTDIR\Cirrova.exe"
  ${EndIf}
SectionEnd

Section "-fin"
  ${If} $Maj = 1
    Exec '"$INSTDIR\Cirrova.exe"'
  ${Else}
    ${IfNot} ${SectionIsSelected} ${SecMenu}
      Delete "$SMPROGRAMS\Cirrova.lnk"
    ${EndIf}
    ${IfNot} ${SectionIsSelected} ${SecBureau}
      Delete "$DESKTOP\Cirrova.lnk"
    ${EndIf}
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

  ; Déjà installé : les cases reprennent les raccourcis présents, un raccourci retiré ne revient donc pas.
  ; Première installation : menu Démarrer oui, Bureau non.
  ReadRegStr $DossierAvant HKCU "${CLE}" "InstallLocation"
  StrCpy $2 1
  StrCpy $3 0
  ${If} $DossierAvant != ""
    ${IfNot} ${FileExists} "$SMPROGRAMS\Cirrova.lnk"
      StrCpy $2 0
    ${EndIf}
    ${If} ${FileExists} "$DESKTOP\Cirrova.lnk"
      StrCpy $3 1
    ${EndIf}
  ${EndIf}
  ClearErrors
  ${GetOptions} $0 "/MENU=" $1
  ${IfNot} ${Errors}
    StrCpy $2 $1
  ${EndIf}
  ClearErrors
  ${GetOptions} $0 "/BUREAU=" $1
  ${IfNot} ${Errors}
    StrCpy $3 $1
  ${EndIf}
  ${If} $2 = 1
    !insertmacro SelectSection ${SecMenu}
  ${Else}
    !insertmacro UnselectSection ${SecMenu}
  ${EndIf}
  ${If} $3 = 1
    !insertmacro SelectSection ${SecBureau}
  ${Else}
    !insertmacro UnselectSection ${SecBureau}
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
  ; Noms exacts : le dossier choisi peut contenir d'autres fichiers.
  Delete "$INSTDIR\Cirrova.exe"
  Delete "$INSTDIR\Cirrova.nouveau.exe"
  Delete "$INSTDIR\Cirrova.ancien*.exe"
  Delete "$INSTDIR\LICENCES-TIERS.txt"
  Delete "$INSTDIR\Desinstaller.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\Cirrova.lnk"
  Delete "$DESKTOP\Cirrova.lnk"
  DeleteRegKey HKCU "${CLE}"
SectionEnd
