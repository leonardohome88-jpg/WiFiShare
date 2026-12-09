; Instalador de WiFi Share Desktop (NSIS 3, Unicode).
; Compilar:  makensis -DSRC=..\..\build\win-x64 -DOUT=..\..\dist\WiFiShare-Setup-1.0.0.exe WiFiShare.nsi
Unicode true
ManifestDPIAware true
RequestExecutionLevel admin
SetCompressor /SOLID lzma

!define APP      "WiFi Share"
!define EXE      "WiFiShare.exe"
!define VERSION  "1.0.0"
!define PUBLISHER "WiFi Share"
!define UNINST   "Software\Microsoft\Windows\CurrentVersion\Uninstall\WiFiShare"
!define RULE_TCP "WiFi Share (TCP 47620-47629)"
!define RULE_UDP "WiFi Share (UDP 47619)"
!ifndef SRC
  !define SRC "..\..\build\win-x64"
!endif
!ifndef OUT
  !define OUT "..\..\dist\WiFiShare-Setup-${VERSION}.exe"
!endif

!include "MUI2.nsh"
!include "x64.nsh"
!include "WinVer.nsh"
!include "LogicLib.nsh"

Name "${APP}"
OutFile "${OUT}"
InstallDir "$PROGRAMFILES64\WiFi Share"
InstallDirRegKey HKLM "${UNINST}" "InstallLocation"
BrandingText "${APP} ${VERSION} · Comparte sin límites, sin cables y sin Internet."
VIProductVersion "${VERSION}.0"
VIAddVersionKey "ProductName" "${APP}"
VIAddVersionKey "FileDescription" "Instalador de ${APP}"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "ProductVersion" "${VERSION}"
VIAddVersionKey "CompanyName" "${PUBLISHER}"
VIAddVersionKey "LegalCopyright" "${PUBLISHER}"

!define MUI_ICON   "..\src\WiFiShare.Desktop\Assets\wifishare.ico"
!define MUI_UNICON "..\src\WiFiShare.Desktop\Assets\wifishare.ico"
!define MUI_ABORTWARNING
!define MUI_WELCOMEPAGE_TITLE "Bienvenido a ${APP} ${VERSION}"
!define MUI_WELCOMEPAGE_TEXT "Este asistente instalará ${APP} en el equipo.$\r$\n$\r$\nWiFi Share envía archivos, carpetas, vídeos e imágenes entre Windows y Android por la red Wi-Fi local, sin Internet, sin nube y sin cables.$\r$\n$\r$\nSe crearán reglas del Firewall de Windows solo para redes privadas, para que tus otros dispositivos puedan encontrar este PC."
; Se abre sin privilegios de administrador (a través del Explorador) para que funcione arrastrar y soltar.
!define MUI_FINISHPAGE_RUN
!define MUI_FINISHPAGE_RUN_FUNCTION LaunchUnelevated
!define MUI_FINISHPAGE_RUN_TEXT "Abrir ${APP} ahora"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_COMPONENTS
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_COMPONENTS
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "Spanish"

Function .onInit
  ${IfNot} ${RunningX64}
    MessageBox MB_ICONSTOP "WiFi Share necesita Windows 10 u 11 de 64 bits."
    Abort
  ${EndIf}
  ${IfNot} ${AtLeastWin10}
    MessageBox MB_ICONSTOP "WiFi Share necesita Windows 10 (versión 1809) o posterior."
    Abort
  ${EndIf}
  SetRegView 64
FunctionEnd

Function LaunchUnelevated
  Exec '"$WINDIR\explorer.exe" "$INSTDIR\${EXE}"'
FunctionEnd

Function un.onInit
  SetRegView 64
FunctionEnd

Section "!WiFi Share (obligatorio)" SecMain
  SectionIn RO
  ; Cerrar una instancia abierta para poder sustituir los archivos.
  nsExec::Exec 'taskkill /IM ${EXE} /F'
  Sleep 500
  SetOutPath "$INSTDIR"
  File /r "${SRC}\*.*"
  WriteUninstaller "$INSTDIR\Desinstalar.exe"

  ; Accesos directos
  CreateDirectory "$SMPROGRAMS\WiFi Share"
  CreateShortcut "$SMPROGRAMS\WiFi Share\WiFi Share.lnk" "$INSTDIR\${EXE}" "" "$INSTDIR\${EXE}" 0
  CreateShortcut "$SMPROGRAMS\WiFi Share\Desinstalar WiFi Share.lnk" "$INSTDIR\Desinstalar.exe"

  ; Reglas de Firewall (solo perfiles privado y de dominio)
  nsExec::Exec 'netsh advfirewall firewall delete rule name="${RULE_TCP}"'
  nsExec::Exec 'netsh advfirewall firewall delete rule name="${RULE_UDP}"'
  nsExec::Exec 'netsh advfirewall firewall add rule name="${RULE_TCP}" dir=in action=allow protocol=TCP localport=47620-47629 profile=private,domain program="$INSTDIR\${EXE}"'
  nsExec::Exec 'netsh advfirewall firewall add rule name="${RULE_UDP}" dir=in action=allow protocol=UDP localport=47619 profile=private,domain program="$INSTDIR\${EXE}"'

  ; Entrada en «Aplicaciones instaladas»
  WriteRegStr HKLM "${UNINST}" "DisplayName" "${APP}"
  WriteRegStr HKLM "${UNINST}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKLM "${UNINST}" "Publisher" "${PUBLISHER}"
  WriteRegStr HKLM "${UNINST}" "DisplayIcon" "$INSTDIR\${EXE}"
  WriteRegStr HKLM "${UNINST}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKLM "${UNINST}" "UninstallString" '"$INSTDIR\Desinstalar.exe"'
  WriteRegStr HKLM "${UNINST}" "QuietUninstallString" '"$INSTDIR\Desinstalar.exe" /S'
  WriteRegDWORD HKLM "${UNINST}" "NoModify" 1
  WriteRegDWORD HKLM "${UNINST}" "NoRepair" 1
  WriteRegDWORD HKLM "${UNINST}" "EstimatedSize" 180000
SectionEnd

Section "Acceso directo en el escritorio" SecDesktop
  CreateShortcut "$DESKTOP\WiFi Share.lnk" "$INSTDIR\${EXE}" "" "$INSTDIR\${EXE}" 0
SectionEnd

Section "«Enviar con WiFi Share» en el menú del Explorador" SecContext
  WriteRegStr HKLM "Software\Classes\*\shell\WiFiShare" "" "Enviar con WiFi Share"
  WriteRegStr HKLM "Software\Classes\*\shell\WiFiShare" "Icon" "$INSTDIR\${EXE}"
  WriteRegStr HKLM "Software\Classes\*\shell\WiFiShare\command" "" '"$INSTDIR\${EXE}" --send "%1"'
  WriteRegStr HKLM "Software\Classes\Directory\shell\WiFiShare" "" "Enviar con WiFi Share"
  WriteRegStr HKLM "Software\Classes\Directory\shell\WiFiShare" "Icon" "$INSTDIR\${EXE}"
  WriteRegStr HKLM "Software\Classes\Directory\shell\WiFiShare\command" "" '"$INSTDIR\${EXE}" --send "%1"'
SectionEnd

Section "Abrir enlaces de vinculación wifishare://" SecProto
  WriteRegStr HKLM "Software\Classes\wifishare" "" "URL:WiFi Share"
  WriteRegStr HKLM "Software\Classes\wifishare" "URL Protocol" ""
  WriteRegStr HKLM "Software\Classes\wifishare\DefaultIcon" "" "$INSTDIR\${EXE},0"
  WriteRegStr HKLM "Software\Classes\wifishare\shell\open\command" "" '"$INSTDIR\${EXE}" "%1"'
SectionEnd

!insertmacro MUI_FUNCTION_DESCRIPTION_BEGIN
  !insertmacro MUI_DESCRIPTION_TEXT ${SecMain} "La aplicación y las reglas del Firewall para redes privadas."
  !insertmacro MUI_DESCRIPTION_TEXT ${SecDesktop} "Icono de WiFi Share en el escritorio."
  !insertmacro MUI_DESCRIPTION_TEXT ${SecContext} "Clic derecho sobre archivos o carpetas → Enviar con WiFi Share."
  !insertmacro MUI_DESCRIPTION_TEXT ${SecProto} "Permite abrir los enlaces de vinculación wifishare:// de otros dispositivos."
!insertmacro MUI_FUNCTION_DESCRIPTION_END

Section "un.WiFi Share" UnMain
  SectionIn RO
  nsExec::Exec 'taskkill /IM ${EXE} /F'
  Sleep 500
  nsExec::Exec 'netsh advfirewall firewall delete rule name="${RULE_TCP}"'
  nsExec::Exec 'netsh advfirewall firewall delete rule name="${RULE_UDP}"'
  DeleteRegKey HKLM "Software\Classes\*\shell\WiFiShare"
  DeleteRegKey HKLM "Software\Classes\Directory\shell\WiFiShare"
  DeleteRegKey HKLM "Software\Classes\wifishare"
  DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "WiFiShare"
  Delete "$DESKTOP\WiFi Share.lnk"
  RMDir /r "$SMPROGRAMS\WiFi Share"
  RMDir /r "$INSTDIR"
  DeleteRegKey HKLM "${UNINST}"
SectionEnd

Section /o "un.Borrar también ajustes, historial y vínculos" UnData
  ; Los archivos recibidos (Descargas\WiFiShare) nunca se borran.
  RMDir /r "$APPDATA\WiFiShare"
  RMDir /r "$TEMP\WiFiShare"
SectionEnd

!insertmacro MUI_UNFUNCTION_DESCRIPTION_BEGIN
  !insertmacro MUI_DESCRIPTION_TEXT ${UnMain} "Quita la aplicación, accesos directos, reglas de Firewall y entradas del registro."
  !insertmacro MUI_DESCRIPTION_TEXT ${UnData} "Elimina la identidad del dispositivo, los dispositivos vinculados, el historial y la configuración. Los archivos recibidos se conservan."
!insertmacro MUI_UNFUNCTION_DESCRIPTION_END
