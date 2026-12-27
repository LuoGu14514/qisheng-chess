#!/usr/bin/env python3
"""Restart server with new server.properties."""
import os, sys, io, subprocess, time, socket
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

SERVER_DIR = r'D:\mc-server\1.20.1-fabric-0.19.5'
LAUNCH = os.path.join(SERVER_DIR, 'fabric-server-launch.jar')

# Use JDK 17 for server (more stable with Fabric 1.20.1 + ARK)
# JDK 25 is too aggressive on bytecode; ARK + Fabric loader 0.19.5 work best with JDK 17
JAVA = r'D:\工具\jdk-17.0.20.1+1\bin\java.exe'

# 1. Kill
print('=== kill old server ===')
subprocess.run(['powershell', '-NoProfile', '-Command',
    "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | "
    "Where-Object { $_.CommandLine -like '*fabric-server-launch*' } | "
    "ForEach-Object { Write-Host ('killed pid ' + $_.ProcessId); Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }"],
    capture_output=True)
time.sleep(3)

# 2. Wait for port to close
print('=== waiting for port 25565 to close ===')
deadline = time.time() + 15
while time.time() < deadline:
    try:
        s = socket.create_connection(('127.0.0.1', 25565), timeout=1)
        s.close()
        time.sleep(1)
    except OSError:
        print('  port closed')
        break
else:
    print('  port still open after 15s, continuing anyway')

# 3. Start
print('=== starting server ===')
flags = 0x00000008 | 0x00000200
cmd = [JAVA, '-Xmx2G', '-Xms1G', '-jar', LAUNCH, 'nogui']
print(f'  java: {JAVA}')
print(f'  cmd: {cmd}')
subprocess.Popen(cmd, cwd=SERVER_DIR, creationflags=flags)

# 4. Wait for port
print('=== waiting for port 25565 OPEN ===')
def is_open(timeout=60):
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            with socket.create_connection(('127.0.0.1', 25565), timeout=1):
                return True
        except OSError:
            time.sleep(1)
    return False

if is_open(60):
    print('  port 25565 OPEN')
else:
    print('  port 25565 TIMEOUT')
    raise SystemExit(1)

# 5. Verify online-mode=off in log
time.sleep(3)
log = os.path.join(SERVER_DIR, 'logs', 'latest.log')
if os.path.exists(log):
    lines = open(log, encoding='utf-8', errors='replace').readlines()
    relevant = [l for l in lines[-60:] if 'online' in l.lower() or 'mode' in l.lower() or 'qisheng_chess' in l.lower() or 'auth' in l.lower()]
    print('\n--- relevant log lines ---')
    print(''.join(relevant[-15:]))