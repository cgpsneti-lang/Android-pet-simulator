const test = require("node:test");
const assert = require("node:assert/strict");
const { EventEmitter } = require("node:events");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const png = "data:image/png;base64,iVBORw0KGgo=";
const second = "data:image/png;base64,AAAA";
function harness() {
  const windows = [], handlers = new Map(), events = new Map();
  const timers = new Map();
  let nextTimer = 0;
  const area = { x: 0, y: 0, width: 1280, height: 720 };
  class Window extends EventEmitter {
    constructor(options) {
      super(); this.options = options; this.webContents = {};
      this.bounds = { x: options.x ?? 100, y: options.y ?? 100, width: options.width, height: options.height };
      this.positions = []; windows.push(this);
    }
    loadFile(file) { this.file = path.basename(file); return Promise.resolve(); }
    getBounds() { return {...this.bounds}; }
    isDestroyed() { return !!this.destroyed; }
    destroy() { if (!this.destroyed) { this.destroyed=true; this.emit("closed"); }}
    setIgnoreMouseEvents(v) { this.clickThrough = v; }
    hide() { this.visible = false; }
    show() { this.visible = true; }
    setAlwaysOnTop() {}
    showInactive() { this.visible = true; }
    setPosition(x,y) { this.positions.push([x,y]); this.bounds.x=x; this.bounds.y=y; }
  }
  const app = new EventEmitter();
  const trays = [];
  class Tray extends EventEmitter { constructor(){super();trays.push(this);} setToolTip(){} setContextMenu(menu){this.menu=menu;} }
  app.whenReady=()=>Promise.resolve();
  app.quit=()=>{};
  app.getPath=()=>"/mock";
  app.getFileIcon=async()=>({});
  const mock = {
    app, BrowserWindow:Window, Tray, Menu:{buildFromTemplate:items=>items},
    ipcMain:{handle:(name,fn)=>handlers.set(name,fn),on:(name,fn)=>events.set(name,fn)},
    screen:{getDisplayMatching:()=>({workArea:area}),getPrimaryDisplay:()=>({workArea:area})},
    dialog:{showOpenDialog:async()=>({filePaths:["/mock/pet.png"]})}
  };
  const fakeFs = {writeFile:async()=>{}, stat:async()=>({size:4}),readFile:async()=>Buffer.from([1,2,3,4])};
  vm.runInNewContext(fs.readFileSync(path.join(__dirname,"main.js"),"utf8"),{
    require:(name)=> name==="electron"?mock:name==="fs/promises"?fakeFs:require(name),
    __dirname, Buffer, process,
    setInterval:(fn)=>{const id=++nextTimer;timers.set(id,fn);return id;},
    clearInterval:(id)=>timers.delete(id),setTimeout,clearTimeout
  });
  return {
    windows, timers, app, trays,
    invoke:(name,win,...args)=>handlers.get(name)({sender:win.webContents},...args),
    send:(name,win,...args)=>events.get(name)({sender:win.webContents},...args),
    tick:()=>[...timers.values()].forEach(fn=>fn())
  };
}
test("control stays stationary; show, pause, replace and hide affect only the image overlay",async()=>{
  const h=harness();
  await Promise.resolve();
  const control=h.windows[0];
  assert.equal(control.file,"index.html");
  assert.equal(control.options.transparent,false);
  assert.equal(h.timers.size,0);
  assert.equal(h.windows.length,1);
  const uploaded=await h.invoke("pet:choose-image",control);
  assert.match(uploaded,/^data:image\/png;base64,/);
  h.tick();
  assert.equal(h.windows.length,1);
  assert.equal(control.positions.length,0);
  const show=h.invoke("pet:show",control,png,true);
  const pet=h.windows[1];
  assert.equal(pet.file,"pet.html");
  assert.equal(pet.options.transparent,true);
  assert.equal(pet.options.skipTaskbar,true);
  assert.equal(pet.options.show,false);
  assert.equal(pet.clickThrough,true);
  assert.equal(await h.invoke("pet:overlay-image",pet),png);
  h.send("pet:overlay-ready",pet,false);
  await show;
  assert.equal(pet.visible,true);
  h.tick();h.tick();
  assert.equal(pet.positions.length,2);
  assert.equal(control.positions.length,0);
  h.send("pet:toggle-movement",control,false);h.tick();
  assert.equal(pet.positions.length,2);
  h.send("pet:toggle-movement",control,true);h.tick();
  assert.equal(pet.positions.length,3);
  const newShow=h.invoke("pet:show",control,second,true);
  const newPet=h.windows[2];
  assert.equal(pet.destroyed,true);
  assert.equal(await h.invoke("pet:overlay-image",newPet),second);
  h.send("pet:overlay-ready",newPet,false);
  await newShow;
  h.tick();
  assert.equal(h.timers.size,1);
  assert.equal(newPet.positions.length,1);
  assert.equal(control.positions.length,0);
  await h.invoke("pet:hide",control);
  assert.equal(newPet.destroyed,true);
  assert.equal(h.timers.size,0);
});
test("invalid image data never creates a floating window",async()=>{
  const h=harness();await Promise.resolve();
  await assert.rejects(h.invoke("pet:show",h.windows[0],"not-an-image",true));
  assert.equal(h.windows.length,1);
});
test("image decoding failure prevents the overlay from showing",async()=>{
  const h=harness();await Promise.resolve();
  const show=h.invoke("pet:show",h.windows[0],png,true);
  const pet=h.windows[1];
  h.send("pet:overlay-ready",pet,true);
  await assert.rejects(show,/decode/);
  assert.equal(pet.destroyed,true);
  assert.equal(h.timers.size,0);
});

test("closing controls keeps the pet moving",async()=>{
  const h=harness(); await Promise.resolve(); await Promise.resolve();
  const control=h.windows[0];
  const show=h.invoke("pet:show",control,png,true);
  const pet=h.windows[1]; h.send("pet:overlay-ready",pet,false); await show;
  let prevented=false; control.emit("close",{preventDefault:()=>{prevented=true;}});
  assert.equal(prevented,true); assert.equal(control.visible,false);
  h.tick(); assert.equal(pet.positions.length,1); assert.equal(pet.destroyed,undefined);
  assert.equal(h.trays.length,1); h.trays[0].emit("click"); assert.equal(control.visible,true);
});
