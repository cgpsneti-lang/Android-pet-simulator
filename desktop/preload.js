const { contextBridge, ipcRenderer } = require("electron");

contextBridge.exposeInMainWorld("petDesktop", {
  chooseImage: () => ipcRenderer.invoke("pet:choose-image"),
  setMovement: (enabled) => ipcRenderer.send("pet:toggle-movement", enabled),
  quit: () => ipcRenderer.send("pet:quit")
});
