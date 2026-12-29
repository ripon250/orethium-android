# PowerShell 7 on Windows. Check one installed build without installing, replacing or uninstalling it.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('localwallet','phoneminer','portfolio')][string]$Name,
    [Parameter(Mandatory)][string]$Apk,
    [Parameter(Mandatory)][ValidatePattern('^[a-fA-F0-9]{64}$')][string]$InputSha256,
    [Parameter(Mandatory)][ValidatePattern('^[a-fA-F0-9]{64}$')][string]$CertificateSha256,
    [Parameter(Mandatory)][string]$Jdk,
    [Parameter(Mandatory)][string]$BuildTools,
    [Parameter(Mandatory)][string]$Adb,
    [Parameter(Mandatory)][ValidatePattern('^[A-Za-z0-9][A-Za-z0-9._-]{0,95}$')][string]$Serial,
    [ValidateRange(1,65535)][int]$Port=5037,
    [Parameter(Mandatory)][ValidateSet('Emulator','Physical')][string]$Mode,
    [switch]$AllowDevelopmentCertificate
)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$PSNativeCommandUseErrorActionPreference=$false
$package='dev.orethium.'+$Name.ToLowerInvariant()
$development=$CertificateSha256 -eq '669a772a0dd1615d9c3add646efa6dce20fdf7c1e366579203f412a5afb07cbb'
if($development -and !$AllowDevelopmentCertificate){throw 'Development certificate requires explicit approval'}
if($Mode -eq 'Physical' -and $Serial -match '^emulator-'){throw 'Physical qualification requires a physical device'}
$adbTool=(Resolve-Path -LiteralPath $Adb).Path
$apkPath=(Resolve-Path -LiteralPath $Apk).Path
if((Get-FileHash -LiteralPath $apkPath).Hash -ne $InputSha256){throw 'APK digest mismatch'}
& "$BuildTools/zipalign.exe" -c -P 16 4 $apkPath
if($LASTEXITCODE -ne 0){throw 'Invalid APK alignment'}
$metadata=& "$BuildTools/aapt.exe" dump badging $apkPath
if($LASTEXITCODE -ne 0 -or
   !($metadata -cmatch ("^package: name='"+[regex]::Escape($package)+"' versionCode='23' versionName='0\.11\.0' ")) -or
   !($metadata -ceq "sdkVersion:'28'") -or !($metadata -ceq "targetSdkVersion:'36'") -or
   ($metadata -match '^application-(debuggable|testOnly)')){throw 'Unexpected APK identity, SDK or flags'}
$permission=if($Name -eq 'localwallet'){'USE_BIOMETRIC'}else{'INTERNET'}
$permissions=@($metadata -match '^uses-permission')
if($permissions.Count -ne 1 -or $permissions[0] -cne "uses-permission: name='android.permission.$permission'"){
    throw 'Unexpected APK permissions'
}
$proof=& "$Jdk/bin/java.exe" -jar "$BuildTools/lib/apksigner.jar" verify --verbose --print-certs $apkPath
if($LASTEXITCODE -ne 0 -or !($proof -ceq 'Verified using v3 scheme (APK Signature Scheme v3): true')){
    throw 'Expected Android v3 verification'
}
$signers=@($proof -match '^Signer #\d+ certificate SHA-256 digest:')
if($signers.Count -ne 1 -or $signers[0] -ne "Signer #1 certificate SHA-256 digest: $CertificateSha256"){
    throw 'Unexpected APK certificate'
}
if((Get-FileHash -LiteralPath $apkPath).Hash -ne $InputSha256){throw 'APK changed during verification'}

function Invoke-Device([string[]]$Arguments) {
    $output=& $adbTool -H localhost -P $Port -s $Serial @Arguments 2>$null
    if($LASTEXITCODE -ne 0){throw 'Could not verify the selected device'}
    return $output
}
function Read-Property([string]$Property){
    $lines=@(Invoke-Device @('shell','getprop',$Property))
    if($lines.Count -gt 1){throw 'Invalid system property'}
    return ([string]($lines -join '')).Trim()
}
if((Invoke-Device @('get-state')) -cne 'device'){throw 'Device is not authorized'}
$api=Read-Property 'ro.build.version.sdk'
$abi=Read-Property 'ro.product.cpu.abi'
$qemu=Read-Property 'ro.kernel.qemu'
$patchDate=$null
if($api -cnotmatch '^[0-9]{2,3}$' -or [int]$api -lt 28){throw 'Unsupported Android SDK'}
if($Mode -eq 'Physical'){
    if($qemu -notin '','0' -or $abi -cne 'arm64-v8a' -or [int]$api -lt 30 -or
       (Read-Property 'ro.build.type') -cne 'user' -or (Read-Property 'ro.debuggable') -cne '0' -or
       (Read-Property 'ro.boot.verifiedbootstate') -cne 'green' -or (Read-Property 'ro.boot.flash.locked') -cne '1' -or
       (Read-Property 'ro.boot.vbmeta.device_state') -cne 'locked' -or (Read-Property 'ro.secure') -cne '1' -or
       (Read-Property 'ro.crypto.state') -cne 'encrypted' -or (Read-Property 'ro.crypto.type') -cne 'file' -or
       (Invoke-Device @('shell','getenforce')) -cne 'Enforcing'){
        throw 'Require a locked ARM64 production device with verified boot, file encryption and enforcing SELinux'
    }
    $patchDate=Read-Property 'ro.build.version.security_patch'
    $parsed=[datetime]::MinValue
    if(![datetime]::TryParseExact($patchDate,'yyyy-MM-dd',[Globalization.CultureInfo]::InvariantCulture,
            [Globalization.DateTimeStyles]::None,[ref]$parsed) -or $parsed -gt [datetime]::UtcNow.Date -or
            $parsed -lt [datetime]::UtcNow.Date.AddDays(-120)){throw 'Require a security patch from the last 120 days'}
} elseif($Serial -cnotmatch '^emulator-[0-9]+$' -or $abi -cne 'x86_64' -or $qemu -cne '1'){
    throw 'Require an x86_64 Android emulator'
}
function Confirm-Installation {
    $files=@(Invoke-Device @('shell','pm','path',$package))
    if($files.Count -ne 1 -or $files[0] -cnotmatch '^package:(/data/app/[A-Za-z0-9._=~/-]+/base\.apk)$'){
        throw 'Require a monolithic installed APK'
    }
    $installed=$Matches[1]
    $hash=Invoke-Device @('shell','sha256sum',$installed)
    if($hash -notmatch ('^'+$InputSha256+'\s+')){throw 'Installed APK bytes do not match'}
}
Confirm-Installation
$hardware='not-run'
if($Mode -eq 'Physical' -and $Name -eq 'localwallet'){
    $challenge=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(6))
    $timer=[Diagnostics.Stopwatch]::StartNew()
    $start=Invoke-Device @('shell','am','start','-W','-n',"$package/.MainActivity",'-a',
        'dev.orethium.localwallet.QUALIFY_HARDWARE','--es','challenge',$challenge)
    if(!($start -match '^Status: ok$')){throw 'Could not open the isolated device check'}
    $reply=Read-Host 'Approve both test operations on the phone. Enter only the 12-character completion code shown after success'
    if($timer.Elapsed.TotalSeconds -gt 180 -or $reply -cne $challenge){throw 'No matching device completion code within three minutes'}
    Confirm-Installation
    $hardware='operator-confirmed-round-trip'
}
[pscustomobject]@{
    Build=23; Package=$package; Mode=$Mode; Api=[int]$api; Abi=$abi
    InstalledApkSha256=$InputSha256; CertificateSha256=$CertificateSha256
    DevelopmentCertificate=$development; HardwareCheck=$hardware
    SecurityPatch=$patchDate; RemoteAttestation=$false; CheckedUtc=[datetime]::UtcNow.ToString('o')
}
