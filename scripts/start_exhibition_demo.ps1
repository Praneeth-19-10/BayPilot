param(
    [string]$DeviceSerial = "",
    [int]$Port = 8000,
    [switch]$ResetDemoDb,
    [switch]$VerifySetupOnly
)

$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Set-Location $RepoRoot

$PythonExe = Join-Path $RepoRoot "venv\Scripts\python.exe"
if (-not (Test-Path $PythonExe)) {
    throw "Virtualenv Python not found at $PythonExe"
}

$RuntimeDir = Join-Path $env:TEMP "baypilot_exhibition_runtime"
$DemoDbPath = Join-Path $RuntimeDir "exhibition_demo.db"
$DiscStore = Join-Path $RuntimeDir "disc_store"
$SourceDb = Join-Path $RepoRoot "parksmart.db"

if (-not (Test-Path $SourceDb)) {
    throw "Base database parksmart.db not found at $SourceDb"
}

New-Item -ItemType Directory -Force -Path $RuntimeDir | Out-Null
New-Item -ItemType Directory -Force -Path $DiscStore | Out-Null

# 1. Initialize or reset isolated exhibition SQLite DB without mutating parksmart.db
if ($ResetDemoDb -or -not (Test-Path $DemoDbPath)) {
    Write-Host "[1/4] Cloning clean isolated exhibition DB from parksmart.db..." -ForegroundColor Cyan
    $InitScript = Join-Path $RuntimeDir "init_exhibition_db.py"
@'
import sqlite3, sys
src, dst = sys.argv[1], sys.argv[2]
with sqlite3.connect(src) as s, sqlite3.connect(dst) as d:
    s.backup(d)
    cur = d.cursor()
    existing = cur.execute("SELECT id FROM floors WHERE mall_id=1 AND floor_code='L4'").fetchone()
    if not existing:
        cur.execute(
            "INSERT INTO floors (mall_id, floor_code, name, floor_level, total_slots, ev_slots, accessible_slots, is_active, created_at) "
            "VALUES (1, 'L4', 'Level 4 (AI Mapped Annex)', 4, 0, 0, 0, 1, CURRENT_TIMESTAMP)"
        )
    d.commit()
print("Exhibition DB ready:", dst)
'@ | Set-Content -Path $InitScript -Encoding UTF8
    & $PythonExe $InitScript $SourceDb $DemoDbPath
    if ($LASTEXITCODE -ne 0) { throw "Failed to initialize exhibition DB." }

    if ($ResetDemoDb -and (Test-Path $DiscStore)) {
        Remove-Item -Recurse -Force $DiscStore
        New-Item -ItemType Directory -Force -Path $DiscStore | Out-Null
    }
} else {
    Write-Host "[1/4] Reusing existing isolated exhibition DB at $DemoDbPath (pass -ResetDemoDb for fresh reset)" -ForegroundColor Cyan
}

# 2. Verify connected ADB device and configure reverse tunnel
Write-Host "[2/4] Verifying ADB USB device and configuring port reverse tcp:$Port..." -ForegroundColor Cyan
$adbRaw = (& adb devices) -split "`r?`n" | Where-Object { $_ -match "\tdevice$" }
$adbLines = @($adbRaw)
if ($adbLines.Count -eq 0) {
    throw "No authorized ADB device found. Connect OnePlus 12R via USB with USB Debugging enabled."
}
if (-not $DeviceSerial) {
    $DeviceSerial = ($adbLines[0].Trim() -split "\s+")[0]
}
Write-Host "Using ADB device: $DeviceSerial" -ForegroundColor Green
& adb -s $DeviceSerial reverse "tcp:$Port" "tcp:$Port"
if ($LASTEXITCODE -ne 0) { throw "adb reverse failed for device $DeviceSerial" }

# 3. Ensure sample exhibition videos exist on phone & scanned in MediaStore
Write-Host "[3/4] Ensuring demo videos are staged in /sdcard/Download/baypilot_demo/..." -ForegroundColor Cyan
& adb -s $DeviceSerial shell "mkdir -p /sdcard/Download/baypilot_demo" | Out-Null
$Videos = @(
    @{ Local = (Join-Path $RepoRoot "ai\evaluation\footage\gemini_car_entry_parking.mp4"); Remote = "/sdcard/Download/baypilot_demo/gemini_car_entry_parking.mp4" },
    @{ Local = (Join-Path $RepoRoot "ai\evaluation\footage\WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4"); Remote = "/sdcard/Download/baypilot_demo/WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4" }
)
foreach ($v in $Videos) {
    if (Test-Path $v.Local) {
        $checkOut = & adb -s $DeviceSerial shell "if [ -f '$($v.Remote)' ]; then echo PRESENT; fi"
        if ($checkOut -notmatch "PRESENT") {
            Write-Host "Pushing $($v.Local) -> $($v.Remote)"
            & adb -s $DeviceSerial push $v.Local $v.Remote
            if ($LASTEXITCODE -ne 0) { throw "Failed to push $($v.Local)" }
            $uri = "file://" + $v.Remote.Replace(" ", "%20")
            & adb -s $DeviceSerial shell "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d '$uri'" | Out-Null
        } else {
            Write-Host "Already staged: $($v.Remote)" -ForegroundColor DarkGray
        }
    }
}

if ($VerifySetupOnly) {
    Write-Host "Setup verified cleanly. Run without -VerifySetupOnly to launch FastAPI server." -ForegroundColor Green
    exit 0
}

# 4. Launch isolated FastAPI backend + AI pipeline
Write-Host "[4/4] Starting BayPilot FastAPI backend on http://127.0.0.1:$Port (Ctrl+C to stop)..." -ForegroundColor Green
$env:PYTHONPATH = $RepoRoot
$env:DATABASE_URL = "sqlite:///$($DemoDbPath.Replace('\', '/'))"
$env:PARKSMART_DISCOVERY_STORAGE_DIR = $DiscStore
$env:ENABLE_BACKGROUND_OVERSTAY_MONITOR = "false"
$env:RAZORPAY_KEY_ID = ""
$env:RAZORPAY_KEY_SECRET = ""

& $PythonExe -m uvicorn backend.app.main:app --host 127.0.0.1 --port $Port
