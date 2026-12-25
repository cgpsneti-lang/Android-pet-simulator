const { contextBridge, ipcRenderer } = require("electron");

contextBridge.exposeInMainWorld("petDesktop", {
  chooseImage: () => ipcRenderer.invoke("pet:choose-image"),
  getSaved: () => ipcRenderer.invoke("pet:get-saved"),
  showPet: (data, enabled) => ipcRenderer.invoke("pet:show", data, enabled),
  hidePet: () => ipcRenderer.invoke("pet:hide"),
  getOverlayImage: () => ipcRenderer.invoke("pet:overlay-image"),
  overlayReady: (error) => ipcRenderer.send("pet:overlay-ready", Boolean(error)),
  setMovement: (enabled) => ipcRenderer.send("pet:toggle-movement", enabled),
  quit: () => ipcRenderer.send("pet:quit")
});
