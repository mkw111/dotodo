const { contextBridge, ipcRenderer } = require("electron");

contextBridge.exposeInMainWorld("dotodoDesktop", {
  openLocal: () => ipcRenderer.invoke("desktop:open-local"),
  openLogin: () => ipcRenderer.invoke("desktop:open-login"),
  kakaoLogin: () => ipcRenderer.invoke("desktop:kakao-login"),
});
