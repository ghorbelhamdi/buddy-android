# Downloads Lucide (ISC) and Tabler (MIT) outline icons and converts them to path data.
# Run from the project root:  powershell -ExecutionPolicy Bypass -File .\fetch-whiteboard-icons.ps1
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$assets = Join-Path $PSScriptRoot 'app\src\main\assets\whiteboard'
$out = Join-Path $assets 'icons'
$tmp = Join-Path $env:TEMP 'wb-icons'
New-Item -ItemType Directory -Force $out, $tmp | Out-Null

function Convert-Shape($n) {
    switch ($n.LocalName) {
        'path' { return $n.d }
        'line' { return "M $($n.x1) $($n.y1) L $($n.x2) $($n.y2)" }
        { $_ -eq 'circle' -or $_ -eq 'ellipse' } {
            if ($_ -eq 'circle') { $rx = [double]$n.r; $ry = $rx } else { $rx = [double]$n.rx; $ry = [double]$n.ry }
            $left = [double]$n.cx - $rx
            $d = 2 * $rx
            return "M $left $($n.cy) a $rx $ry 0 1 0 $d 0 a $rx $ry 0 1 0 $(-$d) 0"
        }
        'rect' {
            $x = [double]$n.x; $y = [double]$n.y; $w = [double]$n.width; $h = [double]$n.height; $r = [double]$n.rx
            return "M $($x+$r) $y H $($x+$w-$r) A $r $r 0 0 1 $($x+$w) $($y+$r) V $($y+$h-$r) A $r $r 0 0 1 $($x+$w-$r) $($y+$h) H $($x+$r) A $r $r 0 0 1 $x $($y+$h-$r) V $($y+$r) A $r $r 0 0 1 $($x+$r) $y Z"
        }
        'polyline' { return "M $($n.points)" }
        'polygon' { return "M $($n.points) Z" }
    }
}

$icons = @{}
$sources = @(
    @{ name = 'lucide'; url = 'https://codeload.github.com/lucide-icons/lucide/zip/refs/heads/main'; dir = 'lucide-main\icons'; root = 'lucide-main' },
    @{ name = 'tabler'; url = 'https://codeload.github.com/tabler/tabler-icons/zip/refs/heads/main'; dir = 'tabler-icons-main\icons\outline'; root = 'tabler-icons-main' }
)

foreach ($s in $sources) {
    $zip = Join-Path $tmp "$($s.name).zip"
    Write-Host "Downloading $($s.name)..."
    Invoke-WebRequest $s.url -OutFile $zip -UseBasicParsing
    Expand-Archive $zip $tmp -Force
    Copy-Item (Join-Path $tmp "$($s.root)\LICENSE") (Join-Path $out "LICENSE-$($s.name).txt")
    foreach ($f in Get-ChildItem (Join-Path $tmp $s.dir) -Filter *.svg) {
        if ($icons.ContainsKey($f.BaseName)) { continue }  # Lucide wins on duplicate names
        [xml]$svg = Get-Content $f.FullName -Raw
        $parts = @(foreach ($n in $svg.SelectNodes('//*')) {
            if ($n.GetAttribute('stroke') -ne 'none' -or $n.LocalName -eq 'svg') { Convert-Shape $n }
        })
        if ($parts.Count) { $icons[$f.BaseName] = [string[]]$parts }
    }
}

[IO.File]::WriteAllText((Join-Path $out 'icons.json'), (ConvertTo-Json $icons -Compress -Depth 3))
[IO.File]::WriteAllText((Join-Path $assets 'LICENSES.md'), "# Whiteboard assets`n`n- icons: Lucide (ISC, https://github.com/lucide-icons/lucide) and Tabler Icons (MIT, https://github.com/tabler/tabler-icons). Full texts in icons/.`n")
Write-Host "Saved $($icons.Count) icons to $out"
