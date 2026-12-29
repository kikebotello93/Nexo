# Descubrimiento LAN de NEXO Bridge

En Windows, abre el menú del icono de bandeja y elige **Diagnóstico LAN**. Comprueba las IPv4, el puerto TCP, el estado de UDP y el pcId. El agente usa las interfaces activas con perfil Privado y direcciones IPv4 privadas donde pudo abrir TCP. El modo exclusivo de loopback no anuncia el PC.

Android envía el texto ASCII exacto `NEXO_DISCOVER_V1` al broadcast de cada subred local, puerto UDP 41792. Windows responde al origen en unicast y también anuncia cada tres segundos al broadcast de cada subred compatible. Las subredes /31 y /32 no tienen broadcast utilizable. UDP no requiere Bonjour. El agente publica además `_nexo-pc._tcp.local.` y conserva `_adbkike._tcp.local.` para Android.

El identificador público es la huella del certificado existente. Android compara el pcId completo, comprueba que el remitente figure en ips y usa la dirección de origen. Solo guarda el destino tras la autenticación TLS y la aceptación de la sesión. Un anuncio no autoriza una vinculación. Android realiza consultas al reconectar y al buscar el PC, sin mantener un receptor de anuncios en segundo plano.

## Firewall de Windows

En PowerShell como administrador, desde la carpeta de la versión instalada, ajusta el puerto TCP al valor de Diagnóstico LAN. Comprueba antes si existen reglas equivalentes. Los comandos de creación se ejecutan una sola vez. Si cambia la ruta del ejecutable, revisa las reglas.

```powershell
$exe = (Resolve-Path .\NEXOBridge.exe).Path
$tcp = 41791
Get-NetConnectionProfile
Get-NetFirewallApplicationFilter -Program $exe | Get-NetFirewallRule | Format-Table DisplayName,Enabled,Profile,Direction,Action

New-NetFirewallRule -Name NexoLanUdp -DisplayName 'NEXO descubrimiento' -Program $exe -Direction Inbound -Action Allow -Profile Private -RemoteAddress LocalSubnet -Protocol UDP -LocalPort 41792
New-NetFirewallRule -Name NexoLanTcp -DisplayName 'NEXO agente' -Program $exe -Direction Inbound -Action Allow -Profile Private -RemoteAddress LocalSubnet -Protocol TCP -LocalPort $tcp

Get-NetFirewallRule -Name NexoLanUdp,NexoLanTcp | Get-NetFirewallPortFilter
Get-NetUDPEndpoint -LocalPort 41792
Get-NetTCPConnection -State Listen -LocalPort $tcp
```

Referencia de [New-NetFirewallRule en Microsoft Learn](https://learn.microsoft.com/powershell/module/netsecurity/new-netfirewallrule).

## Prueba de DHCP

1. Conecta el móvil y el PC a la misma LAN privada sin aislamiento de clientes. Abre NEXO con el PC ya vinculado. Anota el pcId y la IPv4 del diagnóstico.
2. Cuando DHCP asigne otra IPv4 al PC, comprueba que el diagnóstico refleja la dirección nueva con el mismo pcId.
3. Mantén Android en primer plano y comprueba que recupera la sesión y muestra el nuevo destino sin código. Si se desconectó manualmente, pulsa Conectar. También puedes usar **Buscar nueva IP** en el menú del PC.
4. Si UDP aparece como no disponible, comprueba el propietario del puerto con Get-NetUDPEndpoint. El agente reintenta abrir UDP al refrescar la red. La conexión TCP directa sigue disponible. Los broadcasts no cruzan normalmente routers o VLAN.

