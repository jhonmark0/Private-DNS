[CmdletBinding()]
param(
  [ValidateSet('status', 'apply', 'restore')]
  [string]$Action = 'status',
  [string]$BackupPath = '',
  [string]$ResultPath = '',
  [string]$ServersSpec = '',
  [string]$DohTemplateSpec = '',
  [string]$Ipv6Spec = '',
  [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$Servers = @('76.76.2.22', '76.76.10.22')
$Ipv6Servers = @('2606:1a40::22', '2606:1a40:1::22')
$DohTemplate = 'https://dns.controld.com/1zpxdw8bni3'
if ($ServersSpec) {
  $Servers = @($ServersSpec -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ })
}
if ($Ipv6Spec) {
  $Ipv6Servers = @($Ipv6Spec -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ })
}
if ($PSBoundParameters.ContainsKey('DohTemplateSpec')) {
  $DohTemplate = $DohTemplateSpec
}
# Without an encrypted resolver the IPv6 resolvers are unknown, so the router's
# own IPv6 DNS is switched off instead of being replaced.
$script:useIpv6 = [bool]($DohTemplate -and @($Ipv6Servers).Count -gt 0)
$DotHost = '1zpxdw8bni3.dns.controld.com'
$ConflictService = 'ctrld'
$DnsRegistryRoot = 'HKLM:\SYSTEM\CurrentControlSet\Services\Tcpip\Parameters\Interfaces'
$Dns6RegistryRoot = 'HKLM:\SYSTEM\CurrentControlSet\Services\Tcpip6\Parameters\Interfaces'
$script:warnings = @()
$script:planned = @()

function Get-NetInterface {
  param([string]$Guid)
  return [System.Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces() |
    Where-Object { $_.Id -eq $Guid } |
    Select-Object -First 1
}

function ConvertTo-Adapter {
  param($Interface)
  if (-not $Interface) { return $null }
  $ipv4 = $null
  try { $ipv4 = $Interface.GetIPProperties().GetIPv4Properties() } catch {}
  return [pscustomobject]@{
    Name          = $Interface.Name
    InterfaceGuid = $Interface.Id
    ifIndex       = if ($ipv4) { [int]$ipv4.Index } else { 0 }
  }
}

# Windows resolves through every connected adapter, so all of them must use the
# same resolvers for the on state to be truthful.
function Get-TargetAdapters {
  $allowedTypes = @('Ethernet', 'Wireless80211', 'Ppp')
  $nics = @([System.Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces() |
    Where-Object {
      $_.OperationalStatus -eq 'Up' -and
      ($allowedTypes -contains [string]$_.NetworkInterfaceType) -and
      ([string]$_.Description) -notmatch 'Hyper-V|VirtualBox|VMware|VMnet|TAP|OpenVPN|WireGuard|Tailscale|ZeroTier|Loopback|VPN'
    })

  $adapters = @()
  foreach ($nic in $nics) {
    $hasIpv4 = @($nic.GetIPProperties().UnicastAddresses | Where-Object {
        $_.Address.AddressFamily -eq [System.Net.Sockets.AddressFamily]::InterNetwork -and
        -not ([string]$_.Address.IPAddressToString).StartsWith('169.254.')
      }).Count -gt 0
    if (-not $hasIpv4) { continue }

    $adapter = ConvertTo-Adapter -Interface $nic
    if (-not $adapter) { continue }
    if (@($adapters | Where-Object { $_.InterfaceGuid -eq $adapter.InterfaceGuid }).Count -eq 0) {
      $adapters += $adapter
    }
  }
  return @($adapters)
}

# Windows stores DHCPv6 resolvers as a binary blob of 16-byte IPv6 addresses.
function Convert-DnsRegistryValue {
  param($Value)
  if ($null -eq $Value) { return '' }
  if ($Value -isnot [byte[]]) { return [string]$Value }

  if ($Value.Count -eq 16) {
    try {
      $addr = New-Object System.Net.IPAddress -ArgumentList (, ([byte[]]$Value))
      return $addr.IPAddressToString
    } catch {
      $groups = @()
      for ($i = 0; $i -lt 16; $i += 2) {
        $groups += '{0:x}' -f ([int]$Value[$i] * 256 + [int]$Value[$i + 1])
      }
      return ($groups -join ':')
    }
  }

  if ($Value.Count -gt 16 -and ($Value.Count % 16) -eq 0) {
    $list = @()
    for ($offset = 0; $offset -lt $Value.Count; $offset += 16) {
      $slice = New-Object byte[] 16
      [Array]::Copy($Value, $offset, $slice, 0, 16)
      $list += Convert-DnsRegistryValue -Value $slice
    }
    return ($list -join ',')
  }
  return ''
}

function Get-DnsSnapshot {
  param($Adapter, [string]$Root)
  $empty = [pscustomobject]@{ servers = @(); dhcp = $true; known = $false }
  if (-not $Adapter) { return $empty }

  $key = Join-Path $Root ([string]$Adapter.InterfaceGuid)
  $props = Get-ItemProperty -Path $key -ErrorAction SilentlyContinue
  if (-not $props) { return $empty }

  $names = @($props.PSObject.Properties.Name)
  $raw = if ($names -contains 'NameServer') { Convert-DnsRegistryValue -Value $props.NameServer } else { '' }
  $dhcpName = if ($Root -eq $Dns6RegistryRoot) { 'Dhcpv6DNSServers' } else { 'DhcpNameServer' }
  $dhcpRaw = if ($names -contains $dhcpName) { Convert-DnsRegistryValue -Value $props.$dhcpName } else { '' }
  $servers = @($raw -split '[,\s]+' | Where-Object { $_ } | Select-Object -Unique)
  $dhcpServers = @($dhcpRaw -split '[,\s]+' | Where-Object { $_ } | Select-Object -Unique)

  if ($raw) {
    # Windows mirrors DHCP-provided resolvers into NameServer; when the two
    # lists agree the adapter is still using DHCP.
    if ($dhcpServers.Count -gt 0 -and @($servers | Where-Object { $dhcpServers -notcontains $_ }).Count -eq 0) {
      return [pscustomobject]@{ servers = $dhcpServers; dhcp = $true; known = $true }
    }
    return [pscustomobject]@{ servers = $servers; dhcp = $false; known = $true }
  }

  # An empty NameServer still uses the DHCP-provided resolvers, if there are
  # any; that is how a router-announced IPv6 DNS server looks on disk.
  if ($dhcpServers.Count -gt 0) {
    return [pscustomobject]@{ servers = $dhcpServers; dhcp = $true; known = $true }
  }

  # Present-but-empty with no DHCP value is an explicitly cleared list.
  if ($names -contains 'NameServer') {
    return [pscustomobject]@{
      servers = @()
      dhcp    = $false
      known   = $true
    }
  }
  return $empty
}

function Get-AdapterDns {
  param($Adapter)
  if (-not $Adapter) { return @() }
  $snapshot = Get-DnsSnapshot -Adapter $Adapter -Root $DnsRegistryRoot
  if ($snapshot.known) { return @($snapshot.servers) }

  $nic = Get-NetInterface -Guid $Adapter.InterfaceGuid
  if (-not $nic) { return @() }
  return @(
    $nic.GetIPProperties().DnsAddresses |
      Where-Object { $_.AddressFamily -eq [System.Net.Sockets.AddressFamily]::InterNetwork } |
      ForEach-Object { $_.IPAddressToString }
  )
}

function Get-AdapterDns6 {
  param($Adapter)
  if (-not $Adapter) { return @() }

  # The effective list matters here: router-announced IPv6 resolvers never
  # appear in NameServer, but Windows still sends lookups to them.
  if ($Adapter.ifIndex) {
    try {
      $rows = @(Get-DnsClientServerAddress -InterfaceIndex $Adapter.ifIndex -AddressFamily IPv6 -ErrorAction Stop)
      if ($rows.Count -gt 0) {
        $list = @()
        foreach ($row in $rows) { $list += @($row.ServerAddresses | Where-Object { $_ }) }
        return @($list | Select-Object -Unique)
      }
    } catch {
      # Fall back to the registry below.
    }
  }

  $snapshot = Get-DnsSnapshot -Adapter $Adapter -Root $Dns6RegistryRoot
  if ($snapshot.known) { return @($snapshot.servers) }

  $nic = Get-NetInterface -Guid $Adapter.InterfaceGuid
  if (-not $nic) { return @() }
  return @(
    $nic.GetIPProperties().DnsAddresses |
      Where-Object { $_.Address.AddressFamily -eq [System.Net.Sockets.AddressFamily]::InterNetworkV6 } |
      ForEach-Object { $_.IPAddressToString }
  )
}

function Get-ServiceStartType {
  param([string]$Name)
  $value = (Get-ItemProperty -Path "HKLM:\SYSTEM\CurrentControlSet\Services\$Name" -Name Start -ErrorAction SilentlyContinue).Start
  switch ($value) {
    2 { 'Automatic' }
    3 { 'Manual' }
    4 { 'Disabled' }
    default { 'Manual' }
  }
}

function Get-ConflictServiceState {
  $svc = Get-Service -Name $ConflictService -ErrorAction SilentlyContinue
  if (-not $svc) { return $null }
  return [pscustomobject]@{
    name       = $ConflictService
    wasRunning = [bool]($svc.Status -eq 'Running')
    startType  = Get-ServiceStartType -Name $ConflictService
  }
}

function Stop-ConflictService {
  $state = Get-ConflictServiceState
  if (-not $state) { return $null }
  try {
    if ($state.wasRunning) {
      Stop-Service -Name $ConflictService -Force -ErrorAction Stop
      (Get-Service -Name $ConflictService).WaitForStatus('Stopped', '00:00:15')
    }
    Set-Service -Name $ConflictService -StartupType Manual -ErrorAction SilentlyContinue
  } catch {
    $script:warnings += "A DNS service could not be paused, so it may switch this setting back: $($_.Exception.Message)"
  }
  return $state
}

function Restore-ConflictService {
  param($State)
  if (-not $State) { return }
  try {
    $startType = if ($State.startType -in @('Automatic', 'Manual', 'Disabled')) { $State.startType } else { 'Automatic' }
    Set-Service -Name $ConflictService -StartupType $startType -ErrorAction SilentlyContinue
    if ($State.wasRunning) {
      Start-Service -Name $ConflictService -ErrorAction Stop
    }
  } catch {
    $script:warnings += "The DNS service could not be started again: $($_.Exception.Message)"
  }
}

function Test-IsPrivateDns {
  param([string[]]$Dns)
  if ($Dns.Count -ne $script:Servers.Count) { return $false }
  foreach ($server in $script:Servers) {
    if ($Dns -notcontains $server) { return $false }
  }
  return $true
}

function Test-HasPrivateDns {
  param([string[]]$Dns)
  foreach ($server in $script:Servers) {
    if ($Dns -contains $server) { return $true }
  }
  return $false
}

function Test-HasPrivateDns6 {
  param([string[]]$Dns)
  foreach ($server in $script:Ipv6Servers) {
    if ($Dns -contains $server) { return $true }
  }
  return $false
}

function Test-IsPrivateDns6 {
  param([string[]]$Dns)
  if (-not $script:useIpv6) { return (@($Dns).Count -eq 0) }
  if ($Dns.Count -ne $script:Ipv6Servers.Count) { return $false }
  foreach ($server in $script:Ipv6Servers) {
    if ($Dns -notcontains $server) { return $false }
  }
  return $true
}

# Only adapters with a real IPv6 address (not just the link-local one) can send
# lookups over IPv6, so only those need their IPv6 resolvers overridden.
function Test-AdapterHasIpv6 {
  param($Adapter)
  $nic = Get-NetInterface -Guid $Adapter.InterfaceGuid
  if (-not $nic) { return $false }
  foreach ($addr in $nic.GetIPProperties().UnicastAddresses) {
    if ($addr.Address.AddressFamily -ne [System.Net.Sockets.AddressFamily]::InterNetworkV6) { continue }
    $text = [string]$addr.Address.IPAddressToString
    if ($text -like 'fe80:*' -or $text -eq '::1') { continue }
    return $true
  }
  return $false
}

function Test-AdapterOn {
  param($Adapter)
  if (-not (Test-IsPrivateDns -Dns @(Get-AdapterDns -Adapter $Adapter))) { return $false }
  if (-not (Test-AdapterHasIpv6 -Adapter $Adapter)) { return $true }
  return (Test-IsPrivateDns6 -Dns @(Get-AdapterDns6 -Adapter $Adapter))
}

function Wait-PrivateDns {
  param($Adapters, [int]$Seconds = 8)
  $deadline = (Get-Date).AddSeconds($Seconds)
  while ((Get-Date) -lt $deadline) {
    $ready = $true
    foreach ($adapter in $Adapters) {
      if (-not (Test-AdapterOn -Adapter $adapter)) { $ready = $false; break }
    }
    if ($ready) { return $true }
    Start-Sleep -Milliseconds 300
  }
  return $false
}

function Test-AdapterEncrypted {
  param($Adapter)
  if (-not $DohTemplate) { return $false }
  $required = @($script:Servers)
  if ($script:useIpv6 -and (Test-AdapterHasIpv6 -Adapter $Adapter)) { $required += @($script:Ipv6Servers) }
  $key = "HKLM:\SYSTEM\CurrentControlSet\Services\Dnscache\InterfaceSpecificParameters\$($Adapter.InterfaceGuid)\DohInterfaceSettings\Doh"
  foreach ($server in $required) {
    $props = Get-ItemProperty -Path (Join-Path $key $server) -ErrorAction SilentlyContinue
    if (-not $props -or -not $props.DohTemplate) { return $false }
    if (([string]$props.DohTemplate).TrimEnd('/') -ne $DohTemplate.TrimEnd('/')) { return $false }
  }
  return $true
}

function Get-Status {
  $adapters = @(Get-TargetAdapters)
  $interfaces = @()
  $active = $adapters.Count -gt 0
  $firstDns = @()
  $firstDns6 = @()

  foreach ($adapter in $adapters) {
    $dns = @(Get-AdapterDns -Adapter $adapter)
    $dns6 = @(Get-AdapterDns6 -Adapter $adapter)
    $match = Test-IsPrivateDns -Dns $dns
    $match6 = if (Test-AdapterHasIpv6 -Adapter $adapter) { Test-IsPrivateDns6 -Dns $dns6 } else { $true }
    $encrypted = Test-AdapterEncrypted -Adapter $adapter
    if (-not $match -or -not $match6) { $active = $false }
    if (-not $firstDns.Count) { $firstDns = $dns }
    if (-not $firstDns6.Count) { $firstDns6 = $dns6 }
    $interfaces += [pscustomobject]@{
      name      = $adapter.Name
      guid      = [string]$adapter.InterfaceGuid
      dns       = @($dns)
      dns6      = @($dns6)
      active    = [bool]($match -and $match6)
      encrypted = [bool]$encrypted
    }
  }

  $encryptedAll = $false
  if ($adapters.Count -gt 0 -and $DohTemplate) {
    $encryptedAll = $true
    foreach ($iface in $interfaces) {
      if (-not $iface.encrypted) { $encryptedAll = $false; break }
    }
    if (-not $encryptedAll -and $active) {
      $shown = (& netsh dns show encryption 2>$null | Out-String)
      if ($shown -and $shown.Contains($DohTemplate)) {
        $encryptedAll = $true
        foreach ($iface in $interfaces) { $iface.encrypted = $true }
      }
    }
  }

  $isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole(
    [Security.Principal.WindowsBuiltInRole]::Administrator
  )

  $serviceRunning = [bool]((Get-Service -Name $ConflictService -ErrorAction SilentlyContinue).Status -eq 'Running')
  $alias = if ($adapters.Count -gt 0) { ($adapters | ForEach-Object { $_.Name }) -join ' + ' } else { '' }

  return [pscustomobject]@{
    ok             = $true
    active         = [bool]$active
    encrypted      = [bool]($encryptedAll -and $active)
    conflict       = [bool]($serviceRunning -and -not $active)
    serviceRunning = $serviceRunning
    dns            = @($firstDns)
    ipv6           = @($firstDns6)
    interfaces     = @($interfaces)
    interfaceAlias = $alias
    interfaceGuid  = if ($adapters.Count -gt 0) { [string]$adapters[0].InterfaceGuid } else { '' }
    interfaceIndex = if ($adapters.Count -gt 0) { [int]$adapters[0].ifIndex } else { 0 }
    backupExists   = [bool]($BackupPath -and (Test-Path -LiteralPath $BackupPath))
    dohTemplate    = if ($encryptedAll) { $DohTemplate } else { '' }
    hostname       = $DotHost
    isAdmin        = [bool]$isAdmin
    timestamp      = (Get-Date).ToString('o')
  }
}

function Read-Backup {
  if (-not $BackupPath -or -not (Test-Path -LiteralPath $BackupPath)) { return $null }
  try {
    return (Get-Content -LiteralPath $BackupPath -Raw | ConvertFrom-Json)
  } catch {
    $script:warnings += 'The saved DNS backup could not be read. Windows default DNS will be used.'
    return $null
  }
}

function Get-BackupEntries {
  param($Backup)
  $entries = @{}
  if (-not $Backup) { return $entries }

  if ($Backup.version -eq 2 -and $Backup.interfaces) {
    foreach ($entry in @($Backup.interfaces)) {
      if ($entry -and $entry.guid) { $entries[[string]$entry.guid] = $entry }
    }
  } elseif ($Backup.interfaceGuid) {
    $entries[[string]$Backup.interfaceGuid] = [pscustomobject]@{
      guid       = [string]$Backup.interfaceGuid
      alias      = [string]$Backup.interfaceAlias
      servers    = @($Backup.servers | Where-Object { $_ })
      dhcp       = $false
      ipv6       = @()
      ipv6Dhcp   = $true
    }
  }
  return $entries
}

function Save-Backup {
  param($Adapters, $Service)
  if (-not $BackupPath) { return }
  if ($DryRun) {
    foreach ($adapter in $Adapters) {
      $script:planned += "Save current DNS on $($adapter.Name): $((Get-AdapterDns -Adapter $adapter) -join ', ')"
    }
    return
  }

  $existing = Read-Backup
  $entries = Get-BackupEntries -Backup $existing
  $savedAt = (Get-Date).ToString('o')
  $serviceState = $Service
  if ($existing) {
    if ($existing.savedAt) { $savedAt = [string]$existing.savedAt }
    if ($existing.service) { $serviceState = $existing.service }
  }

  foreach ($adapter in $Adapters) {
    $guid = [string]$adapter.InterfaceGuid
    if ($entries.ContainsKey($guid)) { continue }

    $dns = Get-DnsSnapshot -Adapter $adapter -Root $DnsRegistryRoot
    $dns6 = Get-DnsSnapshot -Adapter $adapter -Root $Dns6RegistryRoot
    $alreadyOurs = (Test-IsPrivateDns -Dns @($dns.servers)) -or (Test-IsPrivateDns6 -Dns @($dns6.servers))
    $savedServers = @($dns.servers)
    $dhcp = [bool]$dns.dhcp
    if ($alreadyOurs) {
      # These resolvers belong to the app, so turning off must clear them.
      $savedServers = @()
      $dhcp = $true
    }

    $entries[$guid] = [pscustomobject]@{
      guid     = $guid
      alias    = $adapter.Name
      servers  = @($savedServers)
      dhcp     = $dhcp
      ipv6     = @($dns6.servers)
      ipv6Dhcp = [bool]$dns6.dhcp
    }
  }

  $appliedV4 = @($script:Servers)
  $appliedV6 = if ($script:useIpv6) { @($script:Ipv6Servers) } else { @() }
  if ($existing) {
    if ($existing.appliedServers) { $appliedV4 += @($existing.appliedServers) }
    if ($existing.appliedIpv6) { $appliedV6 += @($existing.appliedIpv6) }
  }

  $backup = [pscustomobject]@{
    version        = 2
    savedAt        = $savedAt
    appliedServers = @($appliedV4 | Where-Object { $_ } | Select-Object -Unique)
    appliedIpv6    = @($appliedV6 | Where-Object { $_ } | Select-Object -Unique)
    service        = $serviceState
    interfaces     = @($entries.Values)
  }

  $parent = Split-Path -Parent $BackupPath
  if ($parent -and -not (Test-Path -LiteralPath $parent)) {
    New-Item -ItemType Directory -Path $parent -Force | Out-Null
  }
  $json = $backup | ConvertTo-Json -Depth 6
  [IO.File]::WriteAllText($BackupPath, $json, (New-Object System.Text.UTF8Encoding($false)))
}

function Enable-EncryptedDns {
  param([string]$Server)
  if (-not $DohTemplate) { return }
  if ($DryRun) {
    $script:planned += "Enable encrypted DNS (DoH) for $Server"
    return
  }

  & netsh dns delete encryption server=$Server protocol=doh 2>$null | Out-Null
  $output = & netsh dns add encryption server=$Server dohtemplate=$DohTemplate autoupgrade=yes udpfallback=yes 2>&1
  if ($LASTEXITCODE -ne 0) {
    $detail = ($output | Out-String).Trim()
    if (-not $detail) { $detail = 'Windows rejected the encrypted DNS setting.' }
    $script:warnings += "Encrypted DNS could not be enabled for ${Server}: $detail"
  }
}

# Windows also resolves through the IPv6 resolvers announced by the router, so
# they are replaced with the filtered resolvers (or switched off when no
# filtered IPv6 resolver is available) while the app is on.
function Set-AdapterDns6 {
  param($Adapter)
  if (-not (Test-AdapterHasIpv6 -Adapter $Adapter)) { return }
  try {
    if ($script:useIpv6) {
      & netsh interface ipv6 set dnsservers "name=$($Adapter.Name)" source=static "address=$($script:Ipv6Servers[0])" register=primary 2>$null | Out-Null
      if ($LASTEXITCODE -ne 0) { throw 'Windows rejected the IPv6 DNS server.' }
      for ($index = 1; $index -lt $script:Ipv6Servers.Count; $index += 1) {
        & netsh interface ipv6 add dnsservers "name=$($Adapter.Name)" "address=$($script:Ipv6Servers[$index])" "index=$($index + 1)" 2>$null | Out-Null
      }
    } else {
      & netsh interface ipv6 set dnsservers "name=$($Adapter.Name)" source=static address=none 2>$null | Out-Null
      if ($LASTEXITCODE -ne 0) { throw 'Windows rejected the IPv6 DNS setting.' }
    }
  } catch {
    $script:warnings += "The IPv6 DNS setting on $($Adapter.Name) could not be changed, so some lookups may bypass the filter."
  }
}

function Restore-AdapterDns6 {
  param($Adapter, $Entry)
  if (-not $Entry) { return }

  $restoreServers = @($Entry.ipv6 | Where-Object { $_ })
  $dhcp = if ($null -eq $Entry.ipv6Dhcp) { $true } else { [bool]$Entry.ipv6Dhcp }
  try {
    if ($dhcp) {
      & netsh interface ipv6 set dnsservers "name=$($Adapter.Name)" source=dhcp 2>$null | Out-Null
    } elseif ($restoreServers.Count -eq 0) {
      & netsh interface ipv6 set dnsservers "name=$($Adapter.Name)" source=static address=none 2>$null | Out-Null
    } else {
      & netsh interface ipv6 set dnsservers "name=$($Adapter.Name)" source=static "address=$($restoreServers[0])" register=primary 2>$null | Out-Null
      for ($index = 1; $index -lt $restoreServers.Count; $index += 1) {
        & netsh interface ipv6 add dnsservers "name=$($Adapter.Name)" "address=$($restoreServers[$index])" "index=$($index + 1)" 2>$null | Out-Null
      }
    }
  } catch {
    $script:warnings += "The IPv6 DNS setting on $($Adapter.Name) could not be restored: $($_.Exception.Message)"
  }
}

function Restore-AdapterDns {
  param($Adapter, $Entry)

  $restoreServers = @()
  $dhcp = $true
  if ($Entry) {
    $restoreServers = @($Entry.servers | Where-Object { $_ })
    $dhcp = [bool]$Entry.dhcp
  }

  if ($dhcp -or $restoreServers.Count -eq 0 -or (Test-HasPrivateDns -Dns $restoreServers)) {
    Set-DnsClientServerAddress -InterfaceIndex $Adapter.ifIndex -ResetServerAddresses -ErrorAction Stop
  } else {
    Set-DnsClientServerAddress -InterfaceIndex $Adapter.ifIndex -ServerAddresses $restoreServers -ErrorAction Stop
  }

  Restore-AdapterDns6 -Adapter $Adapter -Entry $Entry
}

function Undo-Apply {
  param($Adapters)
  $backup = Read-Backup
  $entries = Get-BackupEntries -Backup $backup
  foreach ($adapter in $Adapters) {
    $guid = [string]$adapter.InterfaceGuid
    try {
      if ($entries.ContainsKey($guid)) {
        Restore-AdapterDns -Adapter $adapter -Entry $entries[$guid]
      } elseif (Test-HasPrivateDns -Dns @(Get-AdapterDns -Adapter $adapter)) {
        Set-DnsClientServerAddress -InterfaceIndex $adapter.ifIndex -ResetServerAddresses -ErrorAction SilentlyContinue
        Restore-AdapterDns6 -Adapter $adapter -Entry ([pscustomobject]@{ ipv6 = @(); ipv6Dhcp = $true })
      }
    } catch {
      # Keep the original error; the status call reports what is actually set.
    }
  }
  if ($BackupPath -and (Test-Path -LiteralPath $BackupPath)) {
    Remove-Item -LiteralPath $BackupPath -Force -ErrorAction SilentlyContinue
  }
  Clear-DnsClientCache -ErrorAction SilentlyContinue
}

function Invoke-Apply {
  $adapters = @(Get-TargetAdapters)
  if ($adapters.Count -eq 0) { throw 'No active network connection was found.' }

  $currentAny = $false
  foreach ($adapter in $adapters) {
    if (Test-AdapterOn -Adapter $adapter) { $currentAny = $true }
  }
  $serviceState = if ($currentAny) { $null } else { Get-ConflictServiceState }

  if ($DryRun) {
    Save-Backup -Adapters $adapters -Service $serviceState
    $script:planned += "Stop the $ConflictService service if it is running"
    foreach ($adapter in $adapters) {
      $script:planned += "Set DNS on $($adapter.Name) to $($Servers -join ', ')"
      if ($script:useIpv6) {
        $script:planned += "Set IPv6 DNS on $($adapter.Name) to $($Ipv6Servers -join ', ')"
      } else {
        $script:planned += "Disable IPv6 DNS on $($adapter.Name)"
      }
    }
    foreach ($server in $Servers) { Enable-EncryptedDns -Server $server }
    if ($script:useIpv6) {
      foreach ($server in $Ipv6Servers) { Enable-EncryptedDns -Server $server }
    }
    return [pscustomobject]@{
      ok       = $true
      action   = 'apply'
      dryRun   = $true
      planned  = @($script:planned)
      warnings = @($script:warnings)
      status   = Get-Status
    }
  }

  Save-Backup -Adapters $adapters -Service $serviceState
  Stop-ConflictService | Out-Null

  try {
    foreach ($adapter in $adapters) {
      Set-DnsClientServerAddress -InterfaceIndex $adapter.ifIndex -ServerAddresses $Servers -ErrorAction Stop
      Set-AdapterDns6 -Adapter $adapter
    }
    foreach ($server in $Servers) { Enable-EncryptedDns -Server $server }
    if ($script:useIpv6) {
      foreach ($server in $Ipv6Servers) { Enable-EncryptedDns -Server $server }
    }
    Clear-DnsClientCache -ErrorAction SilentlyContinue
    Wait-PrivateDns -Adapters $adapters -Seconds 8 | Out-Null

    if (-not (Get-Status).active) {
      # One retry, in case another component rewrote the DNS during the switch.
      foreach ($adapter in $adapters) {
        Set-DnsClientServerAddress -InterfaceIndex $adapter.ifIndex -ServerAddresses $Servers -ErrorAction SilentlyContinue
        Set-AdapterDns6 -Adapter $adapter
      }
      Clear-DnsClientCache -ErrorAction SilentlyContinue
      Wait-PrivateDns -Adapters $adapters -Seconds 4 | Out-Null
    }
  } catch {
    Restore-ConflictService -State $serviceState
    Undo-Apply -Adapters $adapters
    throw
  }

  if (-not (Get-Status).active) {
    # Showing Off while some lookups are still filtered is the mismatch this
    # app must never produce, so a failed switch is rolled back completely.
    Restore-ConflictService -State $serviceState
    Undo-Apply -Adapters $adapters
    Clear-DnsClientCache -ErrorAction SilentlyContinue
    $script:warnings += 'The DNS change did not stick, so it was undone. Another DNS tool may be running.'
    return [pscustomobject]@{
      ok       = $false
      action   = 'apply'
      error    = 'Windows kept switching the DNS back. The change was undone.'
      warnings = @($script:warnings)
      status   = Get-Status
    }
  }

  return [pscustomobject]@{
    ok       = $true
    action   = 'apply'
    warnings = @($script:warnings)
    status   = Get-Status
  }
}

function Invoke-Restore {
  $backup = Read-Backup
  $entries = Get-BackupEntries -Backup $backup

  $dohServers = @($Servers)
  if ($script:useIpv6) { $dohServers += @($Ipv6Servers) }
  if ($backup -and $backup.appliedServers) { $dohServers += @($backup.appliedServers) }
  if ($backup -and $backup.appliedIpv6) { $dohServers += @($backup.appliedIpv6) }
  $dohServers = @($dohServers | Where-Object { $_ } | Select-Object -Unique)

  if ($DryRun) {
    foreach ($server in $dohServers) { $script:planned += "Remove encrypted DNS for $server" }
    if ($entries.Count -gt 0) {
      foreach ($entry in $entries.Values) {
        $name = if ($entry.alias) { $entry.alias } else { $entry.guid }
        if (-not $entry.dhcp -and @($entry.servers | Where-Object { $_ }).Count -gt 0) {
          $script:planned += "Restore DNS on $name to $(@($entry.servers) -join ', ')"
        } else {
          $script:planned += "Reset DNS on $name to automatic"
        }
        if ($entry.ipv6Dhcp) {
          $script:planned += "Reset IPv6 DNS on $name to automatic"
        } else {
          $script:planned += "Restore IPv6 DNS on $name"
        }
      }
    } else {
      $script:planned += 'Reset DNS on every connected adapter to automatic'
    }
    return [pscustomobject]@{
      ok       = $true
      action   = 'restore'
      dryRun   = $true
      planned  = @($script:planned)
      warnings = @($script:warnings)
      status   = Get-Status
    }
  }

  foreach ($server in $dohServers) {
    & netsh dns delete encryption server=$Server protocol=doh 2>$null | Out-Null
  }

  $targets = @(Get-TargetAdapters)
  $handled = @{}
  foreach ($guid in $entries.Keys) {
    $adapter = ConvertTo-Adapter -Interface (Get-NetInterface -Guid $guid)
    if (-not $adapter) { continue }
    Restore-AdapterDns -Adapter $adapter -Entry $entries[$guid]
    $handled[$guid] = $true
  }

  # Clean up adapters this backup does not know about, in case an earlier run
  # left the app resolvers behind on a second interface.
  foreach ($adapter in $targets) {
    $guid = [string]$adapter.InterfaceGuid
    if ($handled.ContainsKey($guid)) { continue }
    $leftover4 = Test-HasPrivateDns -Dns @(Get-AdapterDns -Adapter $adapter)
    $leftover6 = Test-HasPrivateDns6 -Dns @(Get-AdapterDns6 -Adapter $adapter)
    if ($leftover4 -or $leftover6) {
      try {
        Set-DnsClientServerAddress -InterfaceIndex $adapter.ifIndex -ResetServerAddresses -ErrorAction Stop
        Restore-AdapterDns6 -Adapter $adapter -Entry ([pscustomobject]@{ ipv6 = @(); ipv6Dhcp = $true })
      } catch {
        $script:warnings += "The DNS on $($adapter.Name) could not be reset: $($_.Exception.Message)"
      }
    }
  }

  Restore-ConflictService -State $(if ($backup) { $backup.service } else { $null })

  if ($BackupPath -and (Test-Path -LiteralPath $BackupPath)) {
    Remove-Item -LiteralPath $BackupPath -Force -ErrorAction SilentlyContinue
  }

  Clear-DnsClientCache -ErrorAction SilentlyContinue
  Start-Sleep -Milliseconds 900

  $remaining = @(Get-TargetAdapters | Where-Object {
      (Test-HasPrivateDns -Dns @(Get-AdapterDns -Adapter $_)) -or
      (Test-HasPrivateDns6 -Dns @(Get-AdapterDns6 -Adapter $_))
    })
  if ($remaining.Count -gt 0) {
    foreach ($adapter in $remaining) {
      Set-DnsClientServerAddress -InterfaceIndex $adapter.ifIndex -ResetServerAddresses -ErrorAction SilentlyContinue
      Restore-AdapterDns6 -Adapter $adapter -Entry ([pscustomobject]@{ ipv6 = @(); ipv6Dhcp = $true })
    }
    Start-Sleep -Milliseconds 700
    $still = @(Get-TargetAdapters | Where-Object {
        (Test-HasPrivateDns -Dns @(Get-AdapterDns -Adapter $_)) -or
        (Test-HasPrivateDns6 -Dns @(Get-AdapterDns6 -Adapter $_))
      })
    if ($still.Count -gt 0) {
      $script:warnings += 'The DNS servers kept switching back. Another DNS tool may still be running.'
    }
  }

  return [pscustomobject]@{
    ok       = $true
    action   = 'restore'
    warnings = @($script:warnings)
    status   = Get-Status
  }
}

function Emit-Result {
  param($Payload)
  $json = $Payload | ConvertTo-Json -Depth 10 -Compress
  if ($ResultPath) {
    $parent = Split-Path -Parent $ResultPath
    if ($parent -and -not (Test-Path -LiteralPath $parent)) {
      New-Item -ItemType Directory -Path $parent -Force | Out-Null
    }
    [IO.File]::WriteAllText($ResultPath, $json, (New-Object System.Text.UTF8Encoding($false)))
  }
  Write-Output $json
}

$payload = $null
try {
  switch ($Action) {
    'status' { $payload = Get-Status }
    'apply' { $payload = Invoke-Apply }
    'restore' { $payload = Invoke-Restore }
  }
} catch {
  $payload = [pscustomobject]@{
    ok       = $false
    action   = $Action
    error    = $_.Exception.Message
    warnings = @($script:warnings)
    status   = $null
  }
}

Emit-Result -Payload $payload
if ($payload.ok -eq $false) { exit 1 }
