const { app, BrowserWindow, ipcMain, net, protocol, safeStorage, shell } = require("electron");
const fs = require("node:fs");
const path = require("node:path");
const { pathToFileURL } = require("node:url");

const scheme = "dotodo";
const appUrl = `${scheme}://app/`;
const localUrl = `${appUrl}local/`;
const serverUrl = !app.isPackaged && process.env.DOTODO_TEST_SERVER_URL
  ? process.env.DOTODO_TEST_SERVER_URL
  : "https://www.save-time.kro.kr/dotodo/";
let sessionToken = null;
let mainWindow = null;

protocol.registerSchemesAsPrivileged([
  { scheme, privileges: { standard: true, secure: true, supportFetchAPI: true } },
]);
if (process.platform === "win32") app.setAppUserModelId("com.dotodo.desktop");

function tokenFile() { return path.join(app.getPath("userData"), "session.bin"); }
async function saveToken(token, remember) {
  if (!remember) {
    await fs.promises.rm(tokenFile(), { force: true });
    sessionToken = token;
    return;
  }
  if (!await safeStorage.isAsyncEncryptionAvailable())
    throw new Error("이 기기에서는 보안 저장소를 사용할 수 없어요. 로그인 유지를 꺼 주세요.");
  const encrypted = await safeStorage.encryptStringAsync(token);
  await fs.promises.writeFile(tokenFile(), encrypted, { mode: 0o600 });
  sessionToken = token;
}
async function clearToken() {
  sessionToken = null;
  await fs.promises.rm(tokenFile(), { force: true });
}
async function restoreToken() {
  try {
    const encrypted = await fs.promises.readFile(tokenFile());
    const restored = await safeStorage.decryptStringAsync(encrypted);
    sessionToken = restored.result;
    if (restored.shouldReEncrypt) await saveToken(sessionToken, true);
  } catch { sessionToken = null; }
}

function frontendDirectory(local) {
  return app.isPackaged
    ? path.join(process.resourcesPath, local ? "frontend-local" : "frontend")
    : path.join(__dirname, "..", "frontend", local ? "dist-local" : "dist-desktop");
}

function isAppSender(event) {
  const url = event.senderFrame?.url || "";
  return event.sender === mainWindow?.webContents && (url === appUrl || url === localUrl);
}

function allowedApi(pathname, method) {
  if (pathname === "/api/health" || pathname === "/api/auth/config") return method === "GET";
  if (["/api/auth/login", "/api/auth/register", "/api/auth/logout",
       "/api/auth/kakao/desktop-exchange"].includes(pathname)) return method === "POST";
  if (pathname === "/api/auth/me") return ["GET", "PUT", "DELETE"].includes(method);
  if (pathname === "/api/workspace") return ["GET", "PUT"].includes(method);
  if (pathname === "/api/workspace/widget") return method === "GET";
  return /^\/api\/workspace\/tasks\/[^/]+\/complete$/.test(pathname) && method === "POST";
}

async function forwardApi(request, url) {
  const pathname = url.pathname;
  if (!allowedApi(pathname, request.method)) return new Response("Not found", { status: 404 });
  const publicEndpoint = ["/api/health", "/api/auth/config", "/api/auth/login",
    "/api/auth/register", "/api/auth/kakao/desktop-exchange"].includes(pathname);
  if (!publicEndpoint && !sessionToken)
    return Response.json({ message: "로그인이 필요해요." }, { status: 401 });
  const body = ["POST", "PUT", "DELETE"].includes(request.method) ? await request.text() : undefined;
  const headers = { "Content-Type": "application/json" };
  if (sessionToken && !publicEndpoint) headers.Authorization = `Bearer ${sessionToken}`;
  if (["/api/auth/login", "/api/auth/register", "/api/auth/kakao/desktop-exchange"].includes(pathname))
    headers["X-Dotodo-Native"] = "1";
  if (pathname === "/api/workspace/widget") headers["X-Dotodo-Widget"] = "1";
  try {
    const response = await net.fetch(new URL(pathname.slice(1) + url.search, serverUrl).toString(), {
      method: request.method, headers, body, redirect: "manual",
    });
    if (response.status >= 300 && response.status < 400)
      return Response.json({ message: "서버 주소를 확인해 주세요." }, { status: 502 });
    if (response.status === 401 && !publicEndpoint) {
      await clearToken();
      setImmediate(() => mainWindow?.webContents.reload());
    }
    if (response.ok && ["/api/auth/login", "/api/auth/register", "/api/auth/kakao/desktop-exchange"].includes(pathname)) {
      const result = await response.json();
      if (typeof result.token !== "string" || !result.token)
        return Response.json({ message: "서버 로그인 응답이 올바르지 않아요." }, { status: 502 });
      const remember = pathname === "/api/auth/kakao/desktop-exchange" || Boolean(JSON.parse(body || "{}").remember);
      try { await saveToken(result.token, remember); }
      catch (error) { return Response.json({ message: error.message }, { status: 503 }); }
      delete result.token;
      return Response.json(result, { status: response.status });
    }
    if (response.ok && (pathname === "/api/auth/logout" ||
        (pathname === "/api/auth/me" && request.method === "DELETE") ||
        (pathname === "/api/auth/me" && request.method === "PUT" && Boolean(JSON.parse(body || "{}").newPassword))))
      await clearToken();
    return response;
  } catch {
    return Response.json({ message: "서버에 연결할 수 없어요." }, { status: 503 });
  }
}

function registerFrontend() {
  protocol.handle(scheme, (request) => {
    const url = new URL(request.url);
    if (url.host !== "app") return new Response("Not found", { status: 404 });
    let pathname;
    try { pathname = decodeURIComponent(url.pathname); }
    catch { return new Response("Bad request", { status: 400 }); }
    if (pathname.startsWith("/api/")) return forwardApi(request, url);
    const local = pathname === "/local/" || pathname.startsWith("/local/");
    const relative = local ? pathname.slice("/local/".length) : pathname.slice(1);
    const root = frontendDirectory(local);
    const file = path.resolve(root, relative || "index.html");
    if (!file.startsWith(root + path.sep)) return new Response("Not found", { status: 404 });
    return net.fetch(pathToFileURL(file).toString());
  });
}

async function exchangeDesktopTicket(ticket) {
  if (!/^[A-Za-z0-9_-]{20,100}$/.test(ticket)) return;
  const response = await net.fetch(new URL("api/auth/kakao/desktop-exchange", serverUrl).toString(), {
    method: "POST", headers: { "Content-Type": "application/json", "X-Dotodo-Native": "1" },
    body: JSON.stringify({ ticket }), redirect: "manual",
  });
  if (!response.ok) return;
  const data = await response.json();
  if (typeof data.token !== "string") return;
  await saveToken(data.token, true);
  mainWindow?.loadURL(appUrl);
}

const pendingTickets = [];
function handleDeepLink(raw) {
  try {
    const url = new URL(raw);
    if (url.protocol !== "dotodo:" || url.hostname !== "auth") return;
    const ticket = url.searchParams.get("ticket");
    if (ticket) {
      if (app.isReady()) void exchangeDesktopTicket(ticket).catch(() => {});
      else pendingTickets.push(ticket);
    }
  } catch { /* Ignore other links. */ }
}

function registerIpc() {
  ipcMain.handle("desktop:open-local", async (event) => {
    if (!isAppSender(event)) return false;
    await mainWindow.loadURL(localUrl); return true;
  });
  ipcMain.handle("desktop:open-login", async (event) => {
    if (!isAppSender(event)) return false;
    await mainWindow.loadURL(appUrl); return true;
  });
  ipcMain.handle("desktop:kakao-login", async (event) => {
    if (!isAppSender(event) || event.senderFrame.url !== appUrl) return false;
    await shell.openExternal(new URL("api/auth/kakao/start?desktop=true", serverUrl).toString());
    return true;
  });
}

function createWindow() {
  const window = new BrowserWindow({
    width: 1200, height: 800, minWidth: 760, minHeight: 580,
    title: "dotodo", backgroundColor: "#f7f8fc",
    webPreferences: {
      preload: path.join(__dirname, "preload.cjs"),
      nodeIntegration: false, contextIsolation: true, sandbox: true,
    },
  });
  mainWindow = window;
  window.webContents.setWindowOpenHandler(() => ({ action: "deny" }));
  window.webContents.on("will-navigate", (event, url) => {
    if (![appUrl, localUrl].includes(url)) event.preventDefault();
  });
  window.loadURL(appUrl);
  window.on("closed", () => { if (mainWindow === window) mainWindow = null; });
}

app.on("open-url", (event, url) => { event.preventDefault(); handleDeepLink(url); });
if (process.platform === "win32") {
  app.requestSingleInstanceLock();
  app.on("second-instance", (_event, argv) => argv.forEach(handleDeepLink));
}
app.whenReady().then(async () => {
  if (app.isPackaged) app.setAsDefaultProtocolClient(scheme);
  await restoreToken();
  registerFrontend(); registerIpc(); createWindow();
  process.argv.forEach(handleDeepLink);
  pendingTickets.splice(0).forEach((ticket) => { void exchangeDesktopTicket(ticket).catch(() => {}); });
  app.on("activate", () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});
app.on("window-all-closed", () => {
  if (process.platform !== "darwin") app.quit();
});
