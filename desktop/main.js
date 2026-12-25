const { app, BrowserWindow, ipcMain, dialog, screen, Tray, Menu } = require("electron");
const path = require("path");
const fs = require("fs/promises");

let controlWindow = null;
let tray = null;
let quitting = false;
let overlay = null;
let moving = true;
let direction = -1;
let moveTimer = null;
const MAX_IMAGE_SIZE = 20 * 1024 * 1024;
const MAX_DATA_LENGTH = Math.ceil(MAX_IMAGE_SIZE / 3) * 4 + 64;
const PET_SIZE = 180;
const mimeTypes = { ".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".webp": "image/webp", ".gif": "image/gif" };
const validImage = data => typeof data === "string" && data.length <= MAX_DATA_LENGTH &&
  /^data:image\/(?:png|jpeg|webp|gif);base64,[A-Za-z0-9+/]+={0,2}$/.test(data);
const webPreferences = () => ({
  preload: path.join(__dirname, "preload.js"),
  contextIsolation: true, nodeIntegration: false, sandbox: true
});
const savedPath = () => path.join(app.getPath("userData"), "selected-pet.txt");

function createControlWindow() {
  controlWindow = new BrowserWindow({
    width: 380, height: 460, center: true, frame: false,
    transparent: false, resizable: false, alwaysOnTop: false,
    backgroundColor: "#172338", webPreferences: webPreferences()
  });
  controlWindow.loadFile(path.join(__dirname, "index.html"));
  controlWindow.on("close", event => {
    if (!quitting) { event.preventDefault(); controlWindow.hide(); }
  });
  controlWindow.on("closed", () => { controlWindow = null; });
}

function stopMovement() {
  if (moveTimer !== null) clearInterval(moveTimer);
  moveTimer = null;
}

function closeOverlay() {
  const current = overlay;
  overlay = null;
  stopMovement();
  if (current && !current.win.isDestroyed()) current.win.destroy();
}

function startMovement(current) {
  stopMovement();
  // This timer captures the image-only window, never the control window.
  moveTimer = setInterval(() => {
    if (overlay !== current || current.win.isDestroyed() || !moving) return;
    const bounds = current.win.getBounds();
    const work = screen.getDisplayMatching(bounds).workArea;
    const left = work.x;
    const right = Math.max(left, work.x + work.width - bounds.width);
    let nextX = bounds.x + direction * 2;
    if (nextX <= left || nextX >= right) direction *= -1;
    nextX = Math.max(left, Math.min(right, nextX));
    current.win.setPosition(nextX, bounds.y);
  }, 35);
}

function requireControl(event) {
  if (!controlWindow || controlWindow.isDestroyed() || event.sender !== controlWindow.webContents)
    throw new Error("Invalid control window.");
}

async function showOverlay(data, enabled) {
  if (!validImage(data)) throw new Error("Invalid or oversized image.");
  closeOverlay();
  moving = enabled !== false;
  direction = -1;
  const display = controlWindow && !controlWindow.isDestroyed()
    ? screen.getDisplayMatching(controlWindow.getBounds()) : screen.getPrimaryDisplay();
  const area = display.workArea;
  const width = Math.min(PET_SIZE, area.width);
  const height = Math.min(PET_SIZE, area.height);
  const win = new BrowserWindow({
    width, height,
    x: Math.max(area.x, area.x + area.width - width - 24),
    y: Math.max(area.y, area.y + area.height - height - 8),
    show: false, frame: false, transparent: true, resizable: false,
    alwaysOnTop: true, skipTaskbar: true, focusable: false,
    hasShadow: false, backgroundColor: "#00000000",
    webPreferences: webPreferences()
  });
  let resolveReady, rejectReady;
  const ready = new Promise((resolve, reject) => { resolveReady = resolve; rejectReady = reject; });
  const current = { win, data, resolveReady, rejectReady, shown: false };
  overlay = current;
  win.setIgnoreMouseEvents(true);
  win.setAlwaysOnTop(true, "floating");
  win.on("closed", () => {
    rejectReady(new Error("Pet window closed."));
    if (overlay === current) { overlay = null; stopMovement(); }
  });
  const timeout = setTimeout(() => rejectReady(new Error("Timed out loading pet image.")), 15000);
  try {
    await Promise.all([win.loadFile(path.join(__dirname, "pet.html")), ready]);
    await fs.writeFile(savedPath(), data, "utf8").catch(() => {});
  } catch (error) {
    if (overlay === current) closeOverlay();
    throw error;
  } finally {
    clearTimeout(timeout);
  }
}

ipcMain.handle("pet:choose-image", async event => {
  requireControl(event);
  const result = await dialog.showOpenDialog(controlWindow, {
    title: "Choose your pet", properties: ["openFile"],
    filters: [{ name: "Pet images", extensions: ["png", "jpg", "jpeg", "webp", "gif"] }]
  });
  if (result.canceled || !result.filePaths[0]) return null;
  const file = result.filePaths[0];
  const mime = mimeTypes[path.extname(file).toLowerCase()];
  if (!mime) throw new Error("Unsupported image type.");
  const stat = await fs.stat(file);
  if (stat.size > MAX_IMAGE_SIZE) throw new Error("Choose an image smaller than 20 MB.");
  const bytes = await fs.readFile(file);
  if (bytes.length > MAX_IMAGE_SIZE) throw new Error("Choose an image smaller than 20 MB.");
  return "data:" + mime + ";base64," + bytes.toString("base64");
});
ipcMain.handle("pet:get-saved", async event => {
  requireControl(event);
  try {
    const data = await fs.readFile(savedPath(), "utf8");
    return validImage(data) ? data : null;
  } catch { return null; }
});
ipcMain.handle("pet:show", async (event, data, enabled) => {
  requireControl(event);
  await showOverlay(data, enabled);
  return true;
});
ipcMain.handle("pet:hide", event => { requireControl(event); closeOverlay(); });
ipcMain.handle("pet:overlay-image", event => {
  if (!overlay || event.sender !== overlay.win.webContents) throw new Error("Invalid pet window.");
  return overlay.data;
});
ipcMain.on("pet:overlay-ready", (event, error) => {
  const current = overlay;
  if (!current || event.sender !== current.win.webContents || current.shown) return;
  if (error) { current.rejectReady(new Error("Could not decode pet image.")); return; }
  current.shown = true;
  current.win.showInactive();
  startMovement(current);
  current.resolveReady();
});
ipcMain.on("pet:toggle-movement", (event, value) => { requireControl(event); moving = !!value; });
ipcMain.on("pet:quit", event => { requireControl(event); controlWindow.hide(); });

function exitApp() { quitting = true; app.quit(); }
async function createTray() {
  const icon = await app.getFileIcon(process.execPath, { size: "small" });
  tray = new Tray(icon);
  tray.setToolTip("Pet Simulator");
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: "Open controls", click: () => controlWindow.show() },
    { label: "Hide pet", click: () => closeOverlay() },
    { type: "separator" },
    { label: "Exit Pet Simulator", click: exitApp }
  ]));
  tray.on("click", () => controlWindow.show());
}

app.whenReady().then(async () => { createControlWindow(); await createTray(); });
app.on("window-all-closed", () => app.quit());
app.on("before-quit", () => { quitting = true; closeOverlay(); });
