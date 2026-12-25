# SPDX-License-Identifier: MPL-2.0
# Copyright (c) Legitimate LLC.
param(
    [Parameter(Mandatory)] [string] $Work,
    [Parameter(Mandatory)] [string] $Output,
    [Parameter(Mandatory)] [string] $Jdk,
    [Parameter(Mandatory)] [string] $Modules
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
# The number every Pictureshow carries, without a test build's suffix.
$version = $env:PICTURESHOW_VERSION ?? [regex]::Match((Get-Content app/build.gradle.kts -Raw), 'versionName = "([0-9.]+)').Groups[1].Value
$build = $env:PICTURESHOW_BUILD_NUMBER ?? '0'
if ($version -notmatch '^[0-9]+\.[0-9]+\.[0-9]+$' -or $build -ne '0') {
    throw 'Use a three-part Pictureshow version. The Store reserves the fourth field, which must be zero.'
}
$env:JAVA_HOME = $Jdk
$msvc = Join-Path $env:VCToolsInstallDir 'bin/Hostx64/x64'
$env:PATH = "$Jdk/bin;$msvc;$env:PATH"
& ./gradlew.bat --no-daemon :desktop:spikeRuntime

# The program's icon holds every size the running window uses; Store artwork comes from the largest.
Add-Type -AssemblyName System.Drawing
$iconFolder = (Resolve-Path desktop/src/main/resources/icon).Path
$icon = [System.Drawing.Image]::FromFile("$iconFolder/256.png")
function Export-SquareIcon([int] $Size, [string] $Path) {
    $bitmap = [System.Drawing.Bitmap]::new($icon, $Size, $Size)
    try { $bitmap.Save($Path, [System.Drawing.Imaging.ImageFormat]::Png) }
    finally { $bitmap.Dispose() }
}
$sizes = 16, 20, 24, 32, 40, 48, 64, 128, 256
$ico = [IO.BinaryWriter]::new([IO.File]::Create("$Work/Pictureshow.ico"))
try {
    $ico.Write([uint16]0); $ico.Write([uint16]1); $ico.Write([uint16]$sizes.Count)
    $offset = 6 + 16 * $sizes.Count
    foreach ($size in $sizes) {
        $length = (Get-Item "$iconFolder/$size.png").Length
        # A side of 256 is written as 0.
        $ico.Write([byte[]](($size % 256), ($size % 256), 0, 0, 1, 0, 32, 0))
        $ico.Write([int]$length); $ico.Write([int]$offset)
        $offset += $length
    }
    foreach ($size in $sizes) { $ico.Write([IO.File]::ReadAllBytes("$iconFolder/$size.png")) }
} finally { $ico.Dispose() }

& jpackage --type app-image --name Pictureshow --dest $Work --input desktop/build/spike-runtime/lib `
    --main-jar desktop.jar --main-class app.pictureshow.desktop.PictureshowLauncherKt --app-version $version `
    --vendor 'Legitimate LLC' --add-modules $Modules --icon "$Work/Pictureshow.ico" `
    --java-options '--enable-native-access=ALL-UNNAMED' `
    --java-options '-Dcompose.interop.blending=true' `
    --java-options '-Dcompose.accessibility.enable=true' `
    --java-options '-Dspike.mpv.library=$APPDIR/../libmpv-2.dll' `
    --java-options '-Dspike.layer.bridge=$APPDIR/../pictureshow-layer.dll' `
    --java-options '-Dpictureshow.windows.music.library=$APPDIR/../pictureshow-music.dll' `
    --java-options '-Dpictureshow.playback.sources=$APPDIR/PlaybackSources'
$image = "$Work/Pictureshow"
foreach ($module in 'jdk.httpserver', 'jdk.accessibility') {
    if (!(Select-String -Quiet -Pattern "\b$([regex]::Escape($module))\b" "$image/runtime/release")) { throw "The runtime needs $module." }
}

$header = "$Work/native/prefix/include/mpv/client.h"
$content = (Get-Content $header -Raw).Replace('__declspec(dllexport)', '__declspec(dllimport)')
Set-Content -LiteralPath $header -Value $content
Push-Location $Work
try {
    $layer = (Resolve-Path "$PSScriptRoot/../../src/native/windows_layer.cpp").Path
    & cl /nologo /EHsc /MT /LD /std:c++17 /I native/prefix/include $layer /link d3d11.lib dxgi.lib user32.lib /OUT:pictureshow-layer.dll
    & cl /nologo /EHsc /MT /LD /std:c++20 "$PSScriptRoot/MusicBridge.cpp" /link windowsapp.lib ole32.lib user32.lib /OUT:pictureshow-music.dll
} finally { Pop-Location }

$offer = "$image/app/PlaybackSources"
Copy-Item "$Work/PlaybackSources" -Destination $offer -Recurse
Copy-Item "$image/runtime/legal/java.base/LICENSE" "$offer/Temurin-LICENSE"
$python = if ($env:pythonLocation) { "$env:pythonLocation/python.exe" } else { 'python' }
& $python desktop/tools/packaging/audit.py --target $image --evidence $offer --prefix "$Work/native/prefix/bin" `
    --supplemental "$Work/native/ucrt64" --binary "$Work/pictureshow-layer.dll" --binary "$Work/pictureshow-music.dll"
& $python desktop/tools/packaging/audit.py --target $image --evidence $offer

# The direct channel uses the standard Windows Installer to register a Start
# menu shortcut and uninstall entry, with no certificate trust step.
$wix = Get-ChildItem "${env:ProgramFiles(x86)}" -Directory -Filter 'WiX Toolset v3*' | Sort-Object Name -Descending | Select-Object -First 1
if ($wix) { $env:PATH = "$($wix.FullName)/bin;$env:PATH" }
& jpackage --type msi --app-image $image --name Pictureshow --app-version $version --vendor 'Legitimate LLC' `
    --dest $Output --win-per-user-install --win-menu --win-menu-group Pictureshow `
    --win-upgrade-uuid 2fcb61b8-69fc-4e9a-a890-9b9764839790
$msi = Get-Item "$Output/Pictureshow-$version.msi"
# In a process of its own: Windows keeps the file open until that process ends, and the hash below reads it.
& (Get-Process -Id $PID).Path -NoProfile -ExecutionPolicy Bypass -File desktop/tools/windows/finish-installer.ps1 $msi.FullName
if ($LASTEXITCODE -ne 0) { throw 'The installer could not be finished.' }

# Build the Store package from the exact same runtime with the Store-only bridge.
$sdk = Get-ChildItem "${env:ProgramFiles(x86)}/Windows Kits/10/bin" -Directory |
    Where-Object { Test-Path "$($_.FullName)/x64/makeappx.exe" } |
    Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (!$sdk) { throw 'Windows SDK MakeAppx not installed' }
Copy-Item "$Work/pictureshow-store.dll" "$image/pictureshow-store.dll"
$cfg = "$image/app/Pictureshow.cfg"
# MSIX redirects temporary files, which can make Java's AF_UNIX pipe bind
# succeed and its connect fail. Use an existing file as the socket directory
# so the bundled JDK takes its built-in TCP loopback fallback at bind time.
$storeOptions = @'
[JavaOptions]
java-options=-Dpictureshow.windows.store.library=$APPDIR/../pictureshow-store.dll
java-options=-Djdk.net.unixdomain.tmpdir=$APPDIR/Pictureshow.cfg
'@
$config = (Get-Content -LiteralPath $cfg -Raw).Replace('[JavaOptions]', $storeOptions)
Set-Content -LiteralPath $cfg -Value $config
[xml] $manifest = Get-Content "$PSScriptRoot/AppxManifest.xml"
$identity = $manifest.Package.Identity
# The Store takes no version that begins with 0.
$identity.Version = ($version -replace '^0\.', '1.') + '.0'
if ([bool]$env:PICTURESHOW_STORE_IDENTITY_NAME -ne [bool]$env:PICTURESHOW_STORE_PUBLISHER) {
    throw 'Supply both Store package identity fields from Partner Center.'
}
if ($env:PICTURESHOW_STORE_IDENTITY_NAME) {
    $identity.Name = $env:PICTURESHOW_STORE_IDENTITY_NAME
    $identity.Publisher = $env:PICTURESHOW_STORE_PUBLISHER
}
$manifest.Save("$image/AppxManifest.xml")
New-Item -ItemType Directory "$image/Assets" | Out-Null
Export-SquareIcon 50 "$image/Assets/StoreLogo.png"
Export-SquareIcon 150 "$image/Assets/Square150x150Logo.png"
Export-SquareIcon 44 "$image/Assets/Square44x44Logo.png"
$icon.Dispose()
$msix = "$Output/Pictureshow-$version-x64.msix"
& "$($sdk.FullName)/x64/makeappx.exe" pack /d $image /p $msix /h SHA256 /o

$evidence = New-Item -Force -ItemType Directory "$Output/evidence"
Copy-Item "$offer/library-imports.json","$offer/ffmpeg-runtime-config.json","$offer/mpv-buildoptions.json" $evidence
Copy-Item "$image/runtime/release" "$evidence/java-runtime-modules.txt"
Get-FileHash -Algorithm SHA256 -Path $msi.FullName,$msix,"$Output/temurin-sources.tar.gz" |
    ForEach-Object { "$($_.Hash.ToLowerInvariant())  $(Split-Path $_.Path -Leaf)" } |
    Set-Content "$Output/SHA256SUMS"
