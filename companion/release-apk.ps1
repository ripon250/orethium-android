# PowerShell 7, Windows Android SDK, JDK 17. For a reviewed unsigned build only.
[CmdletBinding(DefaultParameterSetName='Sign')]
param(
    [Parameter(Mandatory)][ValidateSet('localwallet','phoneminer','portfolio')][string]$Name,
    [Parameter(Mandatory)][string]$UnsignedApk,
    [Parameter(Mandatory)][ValidatePattern('^[a-fA-F0-9]{64}$')][string]$InputSha256,
    [Parameter(Mandatory,ParameterSetName='Sign')][ValidatePattern('^[a-fA-F0-9]{64}$')][string]$PublisherSha256,
    [Parameter(Mandatory)][string]$BuildTools,
    [Parameter(Mandatory)][string]$Jdk,
    [Parameter(Mandatory,ParameterSetName='Sign')][string]$KeyStore,
    [Parameter(Mandatory,ParameterSetName='Sign')][ValidatePattern('^[a-zA-Z0-9._-]{1,128}$')][string]$Alias,
    [Parameter(Mandatory,ParameterSetName='Sign')][string]$OutputApk,
    [Parameter(Mandatory,ParameterSetName='Preflight')][switch]$Preflight
)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$PSNativeCommandUseErrorActionPreference=$false
if($PSCmdlet.ParameterSetName -eq 'Preflight' -and !$Preflight){throw 'Explicit preflight switch required'}
if($PublisherSha256 -eq '669a772a0dd1615d9c3add646efa6dce20fdf7c1e366579203f412a5afb07cbb'){
    throw 'Refusing the local development certificate'
}
if(!$Preflight -and (!$env:OTH_PUBLISH_STORE_PASS -or !$env:OTH_PUBLISH_KEY_PASS)){
    throw 'Require OTH_PUBLISH_STORE_PASS and OTH_PUBLISH_KEY_PASS in the signing environment'
}
function Resolve-LocalFile([string]$Path){
    $item=Get-Item -LiteralPath $Path
    if($item -isnot [IO.FileInfo] -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)){
        throw 'Require a regular file'
    }
    return $item.FullName
}
$java=Resolve-LocalFile "$Jdk/bin/java.exe"
$signer=Resolve-LocalFile "$BuildTools/lib/apksigner.jar"
$aapt=Resolve-LocalFile "$BuildTools/aapt.exe"
$align=Resolve-LocalFile "$BuildTools/zipalign.exe"
$inputFile=Resolve-LocalFile $UnsignedApk
if((Get-Item -LiteralPath $inputFile).Length -gt 128MB){throw 'APK too large'}
if($Preflight){
    $work=[IO.Path]::GetTempPath()
} else {
    $keytool=Resolve-LocalFile "$Jdk/bin/keytool.exe"
    $store=Resolve-LocalFile $KeyStore
    $dest=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputApk)
    if([IO.Path]::GetExtension($dest) -ine '.apk' -or (Test-Path -LiteralPath $dest)){
        throw 'Select a fresh output APK filename'
    }
    $work=[IO.Path]::GetDirectoryName($dest)
}
# Failed signature verification alone cannot distinguish an unsigned APK from a damaged signed APK.
function Confirm-UnsignedContainer([string]$Path){
    $file=[IO.File]::OpenRead($Path)
    try {
        # Only ordinary APKs with a literal, comment-free ZIP footer are supported.
        if($file.Length -lt 38){throw 'Invalid APK footer'}
        $file.Position=$file.Length-22
        $reader=[IO.BinaryReader]::new($file,[Text.Encoding]::UTF8,$true)
        try {
            if($reader.ReadUInt32() -ne 0x06054b50 -or $reader.ReadUInt32() -ne 0){
                throw 'Invalid APK footer'
            }
            $entries=$reader.ReadUInt16()
            if($entries -eq 0 -or $entries -gt 1024 -or $entries -ne $reader.ReadUInt16()){throw 'Unexpected APK entry count'}
            $length=$reader.ReadUInt32()
            $offset=$reader.ReadUInt32()
            if($offset -lt 16 -or $offset+$length -ne $file.Length-22 -or $reader.ReadUInt16() -ne 0){
                throw 'Invalid APK directory'
            }
            $file.Position=$offset-16
            if([Text.Encoding]::ASCII.GetString($reader.ReadBytes(16)) -ceq 'APK Sig Block 42'){
                throw 'Refusing to replace an existing signature block'
            }
        } finally { $reader.Dispose() }
        $file.Position=0
        $zip=[IO.Compression.ZipArchive]::new($file,[IO.Compression.ZipArchiveMode]::Read,$true)
        try {
            $seen=[Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
            $total=0
            foreach($item in $zip.Entries){
                $pathInApk=$item.FullName
                $total+=$item.Length
                if(!$seen.Add($pathInApk) -or $pathInApk -match '(^/|\\|:|(^|/)\.{1,2}(/|$)|//)' -or
                   $total -gt 256MB -or $item.Length -gt 64MB){throw 'Unexpected APK entry'}
                if($pathInApk -match '^META-INF/[^/]+\.(SF|RSA|EC|DSA)$'){throw 'Refusing to replace an existing signature'}
            }
            if($zip.Entries.Count -ne $entries -or !$zip.GetEntry('AndroidManifest.xml') -or !$zip.GetEntry('classes.dex')){
                throw 'Incomplete unsigned APK'
            }
        } finally { $zip.Dispose() }
    } finally { $file.Dispose() }
}
function Confirm-Apk([string]$Path){
    & $align -c -P 16 4 $Path
    if($LASTEXITCODE -ne 0){throw 'Require a 16 KB aligned APK'}
    $details=& $aapt dump badging $Path
    if($LASTEXITCODE -ne 0 -or
        !($details -cmatch "^package: name='dev.orethium\.$Name' versionCode='23' versionName='0\.11\.0' ") -or
        !($details -ceq "sdkVersion:'28'") -or !($details -ceq "targetSdkVersion:'36'") -or
        ($details -match '^application-(debuggable|testOnly)')){
        throw 'Unexpected package, version, SDK or debug settings'
    }
    $tree=& $aapt dump xmltree $Path AndroidManifest.xml
    if($LASTEXITCODE -ne 0 -or !($tree -cmatch 'A: android:allowBackup\(0x01010280\)=\(type 0x12\)0x0$') -or
        !($tree -cmatch 'A: android:usesCleartextTraffic\(0x010104ec\)=\(type 0x12\)0x0$') -or
        @($tree -cmatch '^\s*E: activity ').Count -ne 1 -or
        ($tree -cmatch '^\s*E: (instrumentation|provider|receiver|service|activity-alias) ') -or
        ($tree -cmatch 'A: android:(debuggable|testOnly|allowBackup|usesCleartextTraffic)\(.*\)=\(type 0x12\)0xffffffff$')){
        throw 'Unexpected Android backup, network or component policy'
    }
    $required=if($Name -ceq 'localwallet'){'USE_BIOMETRIC'}else{'INTERNET'}
    $permissions=@($details -match '^uses-permission')
    if($permissions.Count -ne 1 -or $permissions[0] -cne "uses-permission: name='android.permission.$required'"){
        throw 'Unexpected Android permissions'
    }
}
$prefix=Join-Path $work ([guid]::NewGuid().ToString('N'))
$copy="$prefix-input.apk"
$certificate="$prefix.cer"
$signed="$prefix-signed.apk"
try {
    [IO.File]::Copy($inputFile,$copy)
    if((Get-FileHash -LiteralPath $copy).Hash -ne $InputSha256){throw 'Unsigned APK digest mismatch'}
    Confirm-UnsignedContainer $copy
    Confirm-Apk $copy
    & $java -jar $signer verify $copy 2>$null | Out-Null
    if($LASTEXITCODE -eq 0){throw 'Refusing to replace an existing signature'}
    if((Get-FileHash -LiteralPath $copy).Hash -ne $InputSha256){throw 'APK changed during preflight'}
    if($Preflight){
        [pscustomobject]@{Package="dev.orethium.$Name";Build=23;InputSha256=$InputSha256;Signed=$false}
        return
    }
    & $keytool -exportcert -alias $Alias -keystore $store -storepass:env OTH_PUBLISH_STORE_PASS -file $certificate
    if($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath $certificate).Hash -ne $PublisherSha256){
        throw 'Publisher certificate mismatch'
    }
    $cert=[Security.Cryptography.X509Certificates.X509Certificate2]::new($certificate)
    try {
        if($cert.Subject -match 'Android Debug' -or $cert.NotBefore -gt (Get-Date) -or $cert.NotAfter -lt (Get-Date)){
            throw 'Require a currently valid non-debug certificate'
        }
    } finally { $cert.Dispose() }
    & $java -jar $signer sign --ks $store --ks-key-alias $Alias --ks-pass env:OTH_PUBLISH_STORE_PASS --key-pass env:OTH_PUBLISH_KEY_PASS --v3-signing-enabled true --v4-signing-enabled false --out $signed $copy
    if($LASTEXITCODE -ne 0){throw 'APK signing failed'}
    Confirm-Apk $signed
    $proof=& $java -jar $signer verify --verbose --print-certs $signed
    if($LASTEXITCODE -ne 0 -or !($proof -ceq 'Verified using v3 scheme (APK Signature Scheme v3): true')){
        throw 'APK v3 verification failed'
    }
    $signers=@($proof -match '^Signer #\d+ certificate SHA-256 digest:')
    if($signers.Count -ne 1 -or $signers[0] -ne "Signer #1 certificate SHA-256 digest: $PublisherSha256"){
        throw 'Unexpected APK signing identity'
    }
    $hash=(Get-FileHash -LiteralPath $signed).Hash
    [IO.File]::Move($signed,$dest)
    [pscustomobject]@{Package="dev.orethium.$Name";Build=23;Sha256=$hash;CertificateSha256=$PublisherSha256}
} finally {
    foreach($path in $copy,$certificate,$signed){
        if(Test-Path -LiteralPath $path){Remove-Item -LiteralPath $path -Force}
    }
}
