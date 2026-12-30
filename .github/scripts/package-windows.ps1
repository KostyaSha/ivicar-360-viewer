$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$root = Resolve-Path 'desktopApp/build/compose/binaries/main/app/360 Viewer'
$dist = New-Item -ItemType Directory -Force -Path 'dist'
$base = "360-Viewer-v$env:VERSION-windows-x64"
if ($env:PROCESSOR_ARCHITECTURE -ne 'AMD64') { throw 'Expected an x64 runner' }
foreach ($file in '360 Viewer.exe', 'runtime/bin/server/jvm.dll', 'app/360 Viewer.cfg') {
    if (!(Test-Path (Join-Path $root $file) -PathType Leaf)) { throw "Missing $file" }
}
foreach ($module in 'lwjgl', 'lwjgl-bgfx', 'lwjgl-glfw') {
    if (!(Test-Path "$root/app/$module-[0-9]*-natives-windows.jar")) { throw "Missing $module native library" }
}

$jar = Join-Path $dist '360-Viewer.jar'
Copy-Item 'desktopApp/build/libs/360-Viewer.jar' $jar
$java = Start-Process -FilePath "$env:JAVA_HOME\bin\javaw.exe" -ArgumentList '-jar', '360-Viewer.jar' -WorkingDirectory $dist.FullName -PassThru
try {
    $deadline = (Get-Date).AddSeconds(60)
    do {
        Start-Sleep -Seconds 1
        $java.Refresh()
        if ($java.HasExited) { throw "JAR exited with code $($java.ExitCode)" }
    } until ($java.MainWindowTitle -eq '360 Viewer for IVICAR' -or (Get-Date) -ge $deadline)
    if ($java.MainWindowTitle -ne '360 Viewer for IVICAR') { throw 'No JAR window appeared' }
    Write-Host "Universal JAR opened: $($java.MainWindowTitle)"
} finally {
    if (!$java.HasExited) { $java.Kill($true) }
}

# Use the exact same application image for the portable and installed versions.
$zip = Join-Path $dist "$base-portable.zip"
[System.IO.Compression.ZipFile]::CreateFromDirectory($root.Path, $zip, 'Optimal', $true)
$testFolder = Join-Path $env:RUNNER_TEMP 'portable test'
[System.IO.Compression.ZipFile]::ExtractToDirectory($zip, $testFolder)
$exe = Join-Path $testFolder '360 Viewer/360 Viewer.exe'
$viewer = Start-Process -FilePath $exe -PassThru
try {
    $deadline = (Get-Date).AddSeconds(60)
    do {
        Start-Sleep -Seconds 1
        # A jpackage launcher can start a second process to host the JVM.
        $processes = @(Get-Process -Name '360 Viewer' -ErrorAction SilentlyContinue |
            Where-Object { $_.Path -eq $exe })
        if (!$processes.Count) { throw "Portable app exited with code $($viewer.ExitCode)" }
        $window = $processes | Where-Object { $_.MainWindowTitle -eq '360 Viewer for IVICAR' }
    } until ($window -or (Get-Date) -ge $deadline)
    if (!$window) { throw 'No viewer window appeared' }
    Write-Host "Portable application opened: $($window.MainWindowTitle)"
} finally {
    Get-Process -Name '360 Viewer' -ErrorAction SilentlyContinue |
        Where-Object { $_.Path -eq $exe } | Stop-Process -Force
}

# JDK 21 uses the WiX 3 tools installed on the Windows runner.
if (!(Get-Command candle.exe -ErrorAction SilentlyContinue)) {
    $wix = Get-ChildItem "${env:ProgramFiles(x86)}\WiX Toolset v3*\bin\candle.exe" | Select-Object -First 1
    $env:Path = "$($wix.DirectoryName);$env:Path"
}
$arguments = @(
    '--type', 'msi', '--name', '360 Viewer', '--app-image', $root.Path,
    '--app-version', $env:VERSION, '--dest', $dist.FullName,
    '--win-per-user-install', '--win-dir-chooser', '--win-shortcut', '--win-menu',
    '--win-upgrade-uuid', 'DE4694BF-266E-4F85-A8E7-293E751DBC0C'
)
& "$env:JAVA_HOME\bin\jpackage.exe" @arguments
if ($LASTEXITCODE -ne 0) { throw "jpackage exited with code $LASTEXITCODE" }
$installer = Rename-Item -LiteralPath "$dist/360 Viewer-$env:VERSION.msi" -NewName "$base.msi" -PassThru
$windowsInstaller = New-Object -ComObject WindowsInstaller.Installer
$database = $windowsInstaller.GetType().InvokeMember('OpenDatabase', 'InvokeMethod', $null, $windowsInstaller, @($installer.FullName, 0))
if (!$database) { throw 'Windows Installer could not open the MSI database' }
Write-Host 'Windows Installer opened the MSI database'
