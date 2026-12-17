from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
import datetime, json, os, pathlib, shutil, subprocess, urllib.parse, urllib.request

PORT = 8070
HOME = pathlib.Path.home()
SDCARD = pathlib.Path("/sdcard/Download")
APK_DIR = SDCARD / "APKs_Listos_Para_Instalar"
HTML_FILE = HOME / "boveda-503" / "index.html"

def classify(p: pathlib.Path) -> str:
    ext = p.suffix.lower()
    if ext == ".apk": return "APKs"
    if ext in {".zip", ".tar", ".gz", ".7z", ".rar"}: return "Comprimidos"
    if ext in {".pdf", ".md", ".txt", ".doc", ".docx"}: return "Documentos & Skills"
    if ext in {".png", ".jpg", ".jpeg", ".webp", ".gif"}: return "Fotos & Imágenes"
    return "Código & Apps"

def scan_vault():
    roots = [HOME / "sysner-workspace/app", HOME / "hub", HOME / "elite-engineering-ai", HOME / "imperial-chat-pro", SDCARD]
    items = []
    for r in roots:
        if not r.exists(): continue
        for dirpath, dirnames, filenames in os.walk(r):
            dirnames[:] = [d for d in dirnames if d not in {"node_modules", ".git", "__pycache__", ".gradle", "dist", "build"}]
            for fn in sorted(filenames):
                fp = pathlib.Path(dirpath) / fn
                try:
                    st = fp.stat()
                    dt = datetime.datetime.fromtimestamp(st.st_mtime)
                    items.append({
                        "name": fn,
                        "path": str(fp),
                        "size": st.st_size,
                        "date": dt.strftime("%Y-%m-%d"),
                        "time": dt.strftime("%H:%M"),
                        "cat": classify(fp),
                    })
                except OSError:
                    continue
            if str(r) == str(SDCARD):
                dirnames[:] = [d for d in dirnames if d == "APKs_Listos_Para_Instalar"]
    items.sort(key=lambda x: (x["date"], x["time"]), reverse=True)
    return items[:400]

def get_apks_status():
    installed_raw = ""
    try:
        installed_raw = subprocess.check_output(["sh", "-c", "pm list packages 2>/dev/null || cmd package list packages 2>/dev/null"], text=True, timeout=5)
    except Exception:
        pass
    installed_pkgs = [line.replace("package:", "").strip() for line in installed_raw.splitlines() if line.startswith("package:")]
    apks = []
    if APK_DIR.exists():
        for f in sorted(APK_DIR.glob("*.apk")):
            slug = f.stem.lower().replace("-", "").replace("_", "")
            matched = next((pkg for pkg in installed_pkgs if any(tok in pkg.lower().replace(".", "") for tok in [slug[:8], slug[-8:]] if len(tok) >= 4)), None)
            apks.append({"name": f.name, "path": str(f), "size": f.stat().st_size, "installed": bool(matched), "package": matched or ""})
    return {"apks": apks, "totalInstalledAndroid": len(installed_pkgs)}

class VaultHandler(BaseHTTPRequestHandler):
    def send_json(self, data, code=200):
        body = json.dumps(data, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.end_headers()
        self.wfile.write(body)

    def do_OPTIONS(self): self.send_json({}, 204)

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        qs = urllib.parse.parse_qs(parsed.query)
        if parsed.path == "/api/scan":
            return self.send_json({"items": scan_vault()})
        if parsed.path == "/api/apks":
            return self.send_json(get_apks_status())
        if parsed.path == "/api/read":
            fp = pathlib.Path(qs.get("path", [""])[0])
            if not fp.exists(): return self.send_json({"error": "No encontrado"}, 404)
            if fp.suffix.lower() in {".pdf", ".png", ".jpg", ".jpeg", ".webp"}:
                self.send_response(200)
                ctype = "application/pdf" if fp.suffix.lower() == ".pdf" else "image/" + fp.suffix.lower().lstrip(".")
                self.send_header("Content-Type", ctype)
                self.end_headers()
                return self.wfile.write(fp.read_bytes())
            return self.send_json({"path": str(fp), "content": fp.read_text(encoding="utf-8", errors="replace")[:150000]})
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.end_headers()
        self.wfile.write(HTML_FILE.read_bytes())

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))).decode("utf-8"))
        if self.path == "/api/install":
            fp = body.get("path", "")
            subprocess.Popen(["termux-open", fp])
            return self.send_json({"ok": True, "msg": f"Instalador lanzado para {os.path.basename(fp)}"})
        if self.path == "/api/extract":
            fp = pathlib.Path(body.get("path", ""))
            dest = fp.parent / (fp.stem + "_extraido")
            dest.mkdir(parents=True, exist_ok=True)
            if fp.suffix.lower() == ".zip":
                subprocess.run(["unzip", "-o", str(fp), "-d", str(dest)], check=False)
            else:
                subprocess.run(["7z", "x", str(fp), f"-o{dest}", "-y"], check=False)
            return self.send_json({"ok": True, "dest": str(dest)})
        if self.path == "/api/save":
            fp = pathlib.Path(body.get("path", ""))
            fp.write_text(body.get("content", ""), encoding="utf-8")
            return self.send_json({"ok": True})
        if self.path == "/api/push-sysner":
            fp = pathlib.Path(body.get("path", ""))
            payload = {"projectName": fp.stem, "files": [{"path": fp.name, "content": fp.read_text(encoding="utf-8", errors="replace")}]}
            req = urllib.request.Request("http://localhost:8088/api/termux/session", data=json.dumps(payload).encode("utf-8"), headers={"Content-Type": "application/json"})
            with urllib.request.urlopen(req, timeout=15) as r:
                return self.send_json(json.loads(r.read().decode("utf-8")))
        if self.path == "/api/deploy":
            proj = body.get("project", "sysner")
            action = body.get("action", "sync_all")
            MAP = {
                "sysner":    {"dir": str(HOME / "sysner-workspace/app"), "repo": "wilfredo5555t4/Sysner-Ingeniero-Maestro-de-Compilaci-n", "apk": "Sysner-Ingeniero-Maestro.apk", "vercel": True},
                "hub":       {"dir": str(HOME / "hub"), "repo": "wilfredo5555t4/Hub-IA-App", "apk": "Hub-IA.apk", "vercel": True},
                "boveda":    {"dir": str(HOME / "boveda-503"), "repo": "wilfredo5555t4/Boveda-503-App", "apk": "Boveda-503.apk", "vercel": True},
                "elite":     {"dir": str(HOME / "elite-engineering-ai"), "repo": "wilfredo5555t4/elite-engineering-ai", "apk": "ELITE-ENGINEERING-AI.apk", "vercel": False},
                "pulso_nat": {"dir": str(HOME / "pulso"), "repo": "wilfredo5555t4/biosensor-pulso-nativo", "apk": "biosensor-pulso-nativo.apk", "vercel": False},
                "pulso_pro": {"dir": str(HOME / "pulso"), "repo": "wilfredo5555t4/biosensor-pulso-pro", "apk": "biosensor-pulso-pro.apk", "vercel": False},
                "ollama":    {"dir": str(HOME), "repo": "wilfredo5555t4/Ollama-Pocket", "apk": "Ollama-Pocket.apk", "vercel": False},
                "imperial":  {"dir": str(HOME / "imperial-chat-pro"), "repo": "wilfredo5555t4/ImperialBrowserPro", "apk": "ImperialBrowserPro.apk", "vercel": False},
                "codescope": {"dir": str(HOME), "repo": "wilfredo5555t4/CodeScopeChaquopy", "apk": "CodeScopeChaquopy.apk", "vercel": False},
                "codenat":   {"dir": str(HOME), "repo": "wilfredo5555t4/CodeScopeNative", "apk": "CodeScopeNative.apk", "vercel": False},
                "corrector": {"dir": str(HOME), "repo": "wilfredo5555t4/code-corrector-ai", "apk": "code-corrector-ai.apk", "vercel": False},
                "creador":   {"dir": str(HOME), "repo": "wilfredo5555t4/creador-de-aplicaciones-premium", "apk": "creador-de-aplicaciones-premium.apk", "vercel": False},
                "detector":  {"dir": str(HOME), "repo": "wilfredo5555t4/detector-ir-de-codigo", "apk": "detector-ir-de-codigo.apk", "vercel": False},
            }
            cfg = MAP.get(proj)
            if not cfg: return self.send_json({"ok": False, "log": "Proyecto no encontrado"})
            logs = []
            def run_cmd(cmd):
                p = subprocess.run(["bash", "-lc", cmd], cwd=cfg["dir"], capture_output=True, text=True, timeout=180)
                logs.append(f"$ {cmd}\n{(p.stdout + p.stderr).strip()[-1200:]}")
                return p.returncode == 0
            if action == "sync_all" and cfg["repo"]:
                cmd = (
                    'git add -A && (git commit -m "chore(auto-sync): full update APK + Cloud" || true) && '
                    'git push origin main --no-verify && sleep 6 && '
                    f'RUN_ID=$(gh run list -R "{cfg["repo"]}" -L 1 --json databaseId -q ".[0].databaseId") && '
                    f'gh run watch "$RUN_ID" -R "{cfg["repo"]}" && '
                    f'mkdir -p /tmp/apk_sync && gh run download "$RUN_ID" -R "{cfg["repo"]}" -D /tmp/apk_sync && '
                    f'find /tmp/apk_sync -name "*.apk" -exec cp {{}} "{APK_DIR}/{cfg["apk"]}" \; && rm -rf /tmp/apk_sync'
                    + (' && vercel --prod --yes' if cfg["vercel"] else '')
                )
                if run_cmd(cmd):
                    subprocess.Popen(["termux-open", f"{APK_DIR}/{cfg['apk']}"])
                return self.send_json({"ok": True, "log": "\n\n".join(logs) or "Actualización completa."})
            if action == "git_push" and cfg["repo"]:
                run_cmd('git add -A && (git commit -m "chore(boveda-503): sync & update build" || true) && git push origin main --no-verify')
            if action in ("vercel", "sync_all") and cfg["vercel"]:
                run_cmd("vercel --prod --yes")
            if action in ("dl_apk", "sync_all") and cfg["repo"]:
                dl_cmd = f'RUN_ID=$(gh run list -R "{cfg["repo"]}" -L 1 --json databaseId -q ".[0].databaseId") && gh run watch "$RUN_ID" -R "{cfg["repo"]}" && mkdir -p /tmp/apk_sync && gh run download "$RUN_ID" -R "{cfg["repo"]}" -D /tmp/apk_sync && find /tmp/apk_sync -name "*.apk" -exec cp {{}} "{APK_DIR}/{cfg["apk"]}" \; && rm -rf /tmp/apk_sync'
                if run_cmd(dl_cmd):
                    subprocess.Popen(["termux-open", f"{APK_DIR}/{cfg['apk']}"])
            return self.send_json({"ok": True, "log": "\n\n".join(logs) or "Operación completada."})
        return self.send_json({"error": "Ruta no válida"}, 404)

ThreadingHTTPServer(("0.0.0.0", PORT), VaultHandler).serve_forever()
