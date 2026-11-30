Add-Type -AssemblyName System.Drawing
$app = 'C:\Users\orson.JOON\Tools\iqbot-app'
$sizes = @{ 'mipmap-mdpi' = 48; 'mipmap-hdpi' = 72; 'mipmap-xhdpi' = 96; 'mipmap-xxhdpi' = 144 }

foreach ($k in $sizes.Keys) {
    $s = $sizes[$k]
    $bmp = New-Object System.Drawing.Bitmap($s, $s)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = 'AntiAlias'

    # body: rounded dark slate panel
    $bg = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 28, 38, 54))
    $g.FillEllipse($bg, 1, 1, $s - 2, $s - 2)

    # visor
    $visor = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 18, 24, 36))
    $g.FillEllipse($visor, [int]($s * 0.14), [int]($s * 0.24), [int]($s * 0.72), [int]($s * 0.42))

    # eyes: cyan + amber, matching the robot's LED colours
    $eyeL = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 80, 225, 235))
    $eyeR = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 255, 190, 70))
    $d = [int]($s * 0.17)
    $g.FillEllipse($eyeL, [int]($s * 0.26), [int]($s * 0.36), $d, $d)
    $g.FillEllipse($eyeR, [int]($s * 0.57), [int]($s * 0.36), $d, $d)

    # antenna
    $pen = New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(255, 150, 170, 195)), ([float]($s * 0.055))
    $g.DrawLine($pen, [int]($s * 0.5), [int]($s * 0.20), [int]($s * 0.5), [int]($s * 0.06))
    $tip = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 235, 95, 95))
    $g.FillEllipse($tip, [int]($s * 0.42), [int]($s * 0.02), [int]($s * 0.16), [int]($s * 0.16))

    # tracks hint
    $track = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 120, 136, 160))
    $g.FillRectangle($track, [int]($s * 0.20), [int]($s * 0.74), [int]($s * 0.60), [int]($s * 0.10))

    $g.Dispose()
    $out = Join-Path $app ("res\" + $k + "\ic_launcher.png")
    $bmp.Save($out, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    "{0,-16} {1}x{1}  ->  {2} bytes" -f $k, $s, (Get-Item $out).Length
}
