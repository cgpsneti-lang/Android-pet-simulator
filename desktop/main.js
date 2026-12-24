const { app, BrowserWindow, ipcMain, dialog, screen } = require("electron");
const path = require("path");

let win;
let moving = true;
let direction = -1;
let moveTimer;

function createWindow() {
  const area = screen.getPrimaryDisplay().workArea;
  const width = 360;
  const height = 420;
  win = new BrowserWindow({
    width, height,
    x: Math.max(0, area.x + area.width - width - 24),
    y: Math.max(0, area.y + area.height - height - 24),
    frame: false,
    transparent: true,
    resizable: false,
    alwaysOnTop: true,
    skipTaskbar: false,
    backgroundColor: "#00000000",
    webPreferences: {
      preload: path.join(__dirname, "preload.js"),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  });
  win.setAlwaysOnTop(true, "floating");
  win.loadFile(path.join(__dirname, "index.html"));
  win.on("closed", () => { win = null; });
  moveTimer = setInterval(() => {
    if (!win || win.isDestroyed() || !moving) return;
    const bounds = win.getBounds();
    const work = screen.getDisplayMatching(bounds).workArea;
    let nextX = bounds.x + direction * 2;
    if (nextX <= work.x || nextX + bounds.width >= work.x + work.width) {
      direction *= -1;
      nextX = Math.max(work.x, Math.min(work.x + work.width - bounds.width, bounds.x + direction * 2));
    }
    win.setPosition(nextX, bounds.y);
  }, 35);
}

ipcMain.handle("pet:choose-image", async () => {
  const result = await dialog.showOpenDialog(win, {
    title: "Choose your pet",
    properties: ["openFile"],
    filters: [{ name: "Pet images", extensions: ["png", "jpg", "jpeg", "webp", "gif"] }]
  });
  if (result.canceled || !result.filePaths[0]) return null;
  const fs = require("fs");
  const file = result.filePaths[0];
  const ext = path.extname(file).toLowerCase();
  const mime = ({".png":"image/png",".jpg":"image/jpeg",".jpeg":"image/jpeg",".webp":"image/webp",".gif":"image/gif"})[ext] || "image/png";
  return "data:" + mime + ";base64," + fs.readFileSync(file).toString("base64");
});
ipcMain.on("pet:toggle-movement", (_event, value) => { moving = !!value; });
ipcMain.on("pet:quit", () => app.quit());

app.whenReady().then(createWindow);
app.on("window-all-closed", () => app.quit());
app.on("before-quit", () => { if (moveTimer) clearInterval(moveTimer); });
