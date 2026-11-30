Add-Type -AssemblyName System.Drawing
$app = 'C:\Users\orson.JOON\Tools\iqbot-app'

# Master is the transparent robot already verified on this machine.
$master = [System.Drawing.Image]::FromFile("$app\res\drawable-nodpi\robot.png")
"master: $($master.Width) x $($master.Height)"

function Compose([int]$canvas, [double]$fill, [string]$outPath) {
    $bmp = New-Object System.Drawing.Bitmap($canvas, $canvas, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.InterpolationMode = 'HighQualityBicubic'
    $g.SmoothingMode = 'AntiAlias'
    $g.PixelOffsetMode = 'HighQuality'
    $g.Clear([System.Drawing.Color]::Transparent)
    $h = [int]($canvas * $fill)
    $w = [int]($master.Width * $h / $master.Height)
    $x = [int](($canvas - $w) / 2)
    $y = [int](($canvas - $h) / 2)
    $g.DrawImage($master, $x, $y, $w, $h)
    $g.Dispose()
    $dir = Split-Path $outPath -Parent
    New-Item -ItemType Directory -Path $dir -Force | Out-Null
    if (Test-Path $outPath) { Remove-Item $outPath -Force }
    $bmp.Save($outPath, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    "  {0,-44} {1}x{1}" -f $outPath.Replace("$app\res\", ''), $canvas
}

"legacy ic_launcher:"
Compose 48  0.94 "$app\res\mipmap-mdpi\ic_launcher.png"
Compose 72  0.94 "$app\res\mipmap-hdpi\ic_launcher.png"
Compose 96  0.94 "$app\res\mipmap-xhdpi\ic_launcher.png"
Compose 144 0.94 "$app\res\mipmap-xxhdpi\ic_launcher.png"
Compose 192 0.94 "$app\res\mipmap-xxxhdpi\ic_launcher.png"

# Adaptive foreground: 108dp canvas, middle 72dp is the guaranteed-visible
# safe zone, so the robot is kept well inside it.
"adaptive foreground:"
Compose 108 0.58 "$app\res\mipmap-mdpi\ic_fg.png"
Compose 162 0.58 "$app\res\mipmap-hdpi\ic_fg.png"
Compose 216 0.58 "$app\res\mipmap-xhdpi\ic_fg.png"
Compose 324 0.58 "$app\res\mipmap-xxhdpi\ic_fg.png"
Compose 432 0.58 "$app\res\mipmap-xxxhdpi\ic_fg.png"

$master.Dispose()

New-Item -ItemType Directory -Path "$app\res\mipmap-anydpi-v26" -Force | Out-Null
@'
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_bg" />
    <foreground android:drawable="@mipmap/ic_fg" />
</adaptive-icon>
'@ | Set-Content "$app\res\mipmap-anydpi-v26\ic_launcher.xml" -Encoding ascii

@'
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_bg">#F2F4F7</color>
</resources>
'@ | Set-Content "$app\res\values\colors.xml" -Encoding ascii

Remove-Item "$app\ic.b64","$app\ic.jpg" -Force -ErrorAction SilentlyContinue
"done"
