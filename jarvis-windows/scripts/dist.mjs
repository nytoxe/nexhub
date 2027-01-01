/**
 * Fabrique l'installateur Windows, y compris depuis Linux.
 *   node scripts/dist.mjs [dossier de sortie]
 * Il faut « makensis » et les modèles vocaux (ceux de jarvis-android, ou JARVIS_MODELS).
 */
import { execFile, execFileSync } from 'node:child_process'
import { cpSync, existsSync, mkdirSync, readdirSync, readFileSync, renameSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import * as ResEdit from 'resedit'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const out = resolve(process.argv[2] ?? join(root, 'release'))
process.chdir(root)
const { version } = JSON.parse(readFileSync('package.json', 'utf8'))
const electron = JSON.parse(readFileSync('node_modules/electron/package.json', 'utf8')).version
const sherpa = JSON.parse(readFileSync('node_modules/sherpa-onnx-node/package.json', 'utf8')).version
const models = process.env.JARVIS_MODELS ?? '../jarvis-android/app/src/main/assets'
for (const m of ['kws', 'asr', 'tts']) if (!existsSync(join(models, m))) throw new Error(`Modèles vocaux absents : ${join(models, m)}`)

await import('./build.mjs')
const cache = resolve('release/cache'), app = resolve('release/win')
mkdirSync(cache, { recursive: true }); mkdirSync(out, { recursive: true })
rmSync(app, { recursive: true, force: true })

const sh = (cmd, ...args) => execFileSync(cmd, args, { stdio: ['ignore', 'ignore', 'inherit'] })
const zip = join(cache, `electron-v${electron}-win32-x64.zip`), tgz = join(cache, `sherpa-onnx-win-x64-${sherpa}.tgz`)
if (!existsSync(zip)) sh('curl', '-fL', '-o', zip, `https://github.com/electron/electron/releases/download/v${electron}/electron-v${electron}-win32-x64.zip`)
if (!existsSync(tgz)) sh('curl', '-fL', '-o', tgz, `https://registry.npmjs.org/sherpa-onnx-win-x64/-/sherpa-onnx-win-x64-${sherpa}.tgz`)

sh('unzip', '-q', zip, '-d', app)
const res = join(app, 'resources')
rmSync(join(res, 'default_app.asar'), { force: true })
for (const f of readdirSync(join(app, 'locales'))) if (!['fr.pak', 'en-US.pak'].includes(f)) rmSync(join(app, 'locales', f))

const modules = join(res, 'app', 'node_modules')
mkdirSync(join(modules, 'sherpa-onnx-win-x64'), { recursive: true })
sh('tar', '-xzf', tgz, '-C', join(modules, 'sherpa-onnx-win-x64'), '--strip-components=1')
cpSync('node_modules/sherpa-onnx-node', join(modules, 'sherpa-onnx-node'), { recursive: true })
cpSync('dist', join(res, 'app', 'dist'), { recursive: true })
writeFileSync(join(res, 'app', 'package.json'), JSON.stringify({ name: 'jarvis-windows', productName: 'JARVIS', version, main: 'dist/main.js' }))
cpSync('bin', join(res, 'bin'), { recursive: true })
// La voix neuronale, lourde, a son propre installateur : le premier reste assez léger pour se télécharger.
for (const m of ['kws', 'asr']) cpSync(join(models, m), join(res, 'models', m), { recursive: true, dereference: true })

// Nom, version et icône du programme.
const exe = ResEdit.NtExecutable.from(readFileSync(join(app, 'electron.exe')), { ignoreCert: true })
const resource = ResEdit.NtExecutableResource.from(exe)
const icons = ResEdit.Data.IconFile.from(readFileSync('assets/icon.ico')).icons.map(i => i.data)
for (const g of ResEdit.Resource.IconGroupEntry.fromEntries(resource.entries)) ResEdit.Resource.IconGroupEntry.replaceIconsForResource(resource.entries, g.id, g.lang, icons)
const info = ResEdit.Resource.VersionInfo.fromEntries(resource.entries)[0]
const numbers = [...version.split('.').map(Number), 0]
info.setFileVersion(...numbers); info.setProductVersion(...numbers)
info.setStringValues(info.getAllLanguagesForStringValues()[0], { ProductName: 'JARVIS', FileDescription: 'JARVIS', InternalName: 'JARVIS', OriginalFilename: 'JARVIS.exe', FileVersion: version, ProductVersion: version, CompanyName: 'JARVIS', LegalCopyright: '' })
info.outputToResourceEntries(resource.entries)
resource.outputResource(exe)
writeFileSync(join(app, 'electron.exe'), Buffer.from(exe.generate()))
renameSync(join(app, 'electron.exe'), join(app, 'JARVIS.exe'))

const size = d => readdirSync(d, { withFileTypes: true }).reduce((n, e) => n + (e.isDirectory() ? size(join(d, e.name)) : statSync(join(d, e.name)).size), 0)
const nsis = (script, file, src) => new Promise((ok, no) => execFile('makensis', ['-V2', `-DVERSION=${version}`, `-DSRC=${src}`, `-DOUT=${file}`, `-DICON=${resolve('assets/icon.ico')}`, `-DSIZE=${Math.round(size(src) / 1024)}`, script], (e, log) => {
  if (e) return no(new Error(log))
  console.log(`${file} : ${Math.round(statSync(file).size / 1e6)} Mo`)
  ok()
}))
await Promise.all([
  nsis('installer/jarvis.nsi', join(out, `JARVIS-Setup-${version}.exe`), app),
  nsis('installer/voix.nsi', join(out, `JARVIS-Voix-${version}.exe`), resolve(models, 'tts')),
])
