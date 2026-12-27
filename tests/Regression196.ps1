$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$src='app/src/main/java/local/adb/manager'
$baseline=Join-Path $root "build/lot195/$src"
foreach($name in 'Main','AdbClient','FilePanels','PhoneReceiver','PhoneFiles','DualExplorer','PcCaptures'){
    if((Get-FileHash "$baseline/$name.java").Hash -ne (Get-FileHash "$root/$src/$name.java").Hash){
        throw "Cambio de la ruta protegida: $name"
    }
}
$ui=Get-Content "$root/$src/BridgePrototype.java" -Raw -Encoding utf8
if(!$ui.Contains('TV · Conexión ADB 1.8') -or !$ui.Contains('dialog.dismiss(); adb.run();') -or
   $ui.IndexOf('adb.run();') -gt $ui.IndexOf('new BridgeLink(')){throw 'Acceso TV alterado'}
Write-Output 'PASS 1.8 TV shortcut and 1.9.5 reference files'
