; ChineseTahil Core
; Copyright (c) 2026 The ChineseTahil developers
; Distributed under the MIT software license, see the accompanying
; file LICENSE or https://opensource.org/licenses/MIT.
Unicode True
!ifndef DISTDIR
  !define DISTDIR "dist"
!endif
Name "CTWallet Desktop"
OutFile "${DISTDIR}\CTWallet-Desktop-Setup-1.0.1.exe"
InstallDir "$LOCALAPPDATA\Programs\CTWallet Desktop"
InstallDirRegKey HKCU "Software\CTWallet Desktop" "InstallDir"
RequestExecutionLevel user
SetCompressor /SOLID lzma
VIProductVersion "1.0.1.0"
VIAddVersionKey "ProductName" "CTWallet Desktop"
VIAddVersionKey "CompanyName" "The ChineseTahil developers"
VIAddVersionKey "FileDescription" "CTWallet Desktop — dompet ChineseTahil untuk Windows"
VIAddVersionKey "FileVersion" "1.0.1.0"
VIAddVersionKey "LegalCopyright" "Copyright (c) 2026 The ChineseTahil developers"

!include "MUI2.nsh"
!define MUI_ICON "build\icon.ico"
!define MUI_UNICON "build\icon.ico"
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_LICENSE "..\LICENSE"
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "Indonesian"
!insertmacro MUI_LANGUAGE "English"
!insertmacro MUI_LANGUAGE "SimpChinese"

Function .onVerifyInstDir
  ; Tolak akar drive dan folder yang terlalu umum: uninstall menghapus
  ; $INSTDIR secara rekursif, jadi foldernya harus khusus aplikasi ini.
  StrLen $0 $INSTDIR
  IntCmp $0 3 bad bad ok
  bad:
    Abort
  ok:
FunctionEnd

Section "CTWallet Desktop" SecMain
  SetOutPath "$INSTDIR"
  File /r "${DISTDIR}\win-unpacked\*.*"
  WriteUninstaller "$INSTDIR\Uninstall CTWallet Desktop.exe"
  WriteRegStr HKCU "Software\CTWallet Desktop" "InstallDir" "$INSTDIR"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\CTWallet Desktop" "DisplayName" "CTWallet Desktop"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\CTWallet Desktop" "DisplayVersion" "1.0.1"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\CTWallet Desktop" "Publisher" "The ChineseTahil developers"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\CTWallet Desktop" "DisplayIcon" "$INSTDIR\CTWallet Desktop.exe"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\CTWallet Desktop" "UninstallString" "$\"$INSTDIR\Uninstall CTWallet Desktop.exe$\""
  CreateShortcut "$DESKTOP\CTWallet Desktop.lnk" "$INSTDIR\CTWallet Desktop.exe"
  CreateDirectory "$SMPROGRAMS\CTWallet Desktop"
  CreateShortcut "$SMPROGRAMS\CTWallet Desktop\CTWallet Desktop.lnk" "$INSTDIR\CTWallet Desktop.exe"
SectionEnd

Section "Uninstall"
  ; Hanya hapus rekursif bila folder ini benar folder CTWallet Desktop.
  IfFileExists "$INSTDIR\CTWallet Desktop.exe" +3 0
    MessageBox MB_OK|MB_ICONSTOP "Folder instalasi tidak dikenali; uninstall dibatalkan demi keamanan."
    Abort
  Delete "$DESKTOP\CTWallet Desktop.lnk"
  Delete "$SMPROGRAMS\CTWallet Desktop\CTWallet Desktop.lnk"
  RMDir "$SMPROGRAMS\CTWallet Desktop"
  RMDir /r "$INSTDIR"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\CTWallet Desktop"
  DeleteRegKey HKCU "Software\CTWallet Desktop"
SectionEnd
