// Conexão Web Bluetooth com tags iTag e um pequeno estado global para o React.
//  - 0x1802 / 0x2A06  apito: 0 parar, 1 baixo, 2 alto
//  - 0xFFE0 / 0xFFE1  botão (notify)
//  - 0x180F / 0x2A19  bateria % (read, notify)
import { useSyncExternalStore } from 'react'

const S = { alert: 0x1802, link: 0x1803, bat: 0x180f, btn: 0xffe0, info: 0x180a }
const C = { level: 0x2a06, bat: 0x2a19, btn: 0xffe1 }
const OPT = [S.alert, S.link, S.bat, S.btn, S.info]

export type TagView = {
  id: string
  name: string
  connected: boolean
  battery: number | null
  lastSeen: number | null
  ringOnPress: boolean
  alertOnDisconnect: boolean
  canBeep: boolean
  hasButton: boolean
}

export type LogEntry = { time: number; text: string }

type Internal = TagView & {
  dev: BluetoothDevice
  wanted: boolean
  chars: { alert?: BluetoothRemoteGATTCharacteristic; bat?: BluetoothRemoteGATTCharacteristic; btn?: BluetoothRemoteGATTCharacteristic }
  presses: number
  timer?: number
}

type State = { tags: TagView[]; log: LogEntry[]; alarm: string | null; diag: string; error: string | null }

const tags = new Map<string, Internal>()
let state: State = { tags: [], log: [], alarm: null, diag: '', error: null }
const subs = new Set<() => void>()
let onNotice: ((kind: 'info' | 'success' | 'warning' | 'error', text: string) => void) | null = null

function emit(patch: Partial<State> = {}) {
  state = {
    ...state,
    ...patch,
    tags: [...tags.values()].map(({ dev, wanted, chars, presses, timer, ...v }) => ({ ...v })),
  }
  subs.forEach((f) => f())
}

export function useBle() {
  return useSyncExternalStore(
    (f) => { subs.add(f); return () => subs.delete(f) },
    () => state,
  )
}

export function setNotice(f: typeof onNotice) { onNotice = f }

export const bluetoothAvailable = typeof navigator !== 'undefined' && 'bluetooth' in navigator

function log(text: string) {
  emit({ log: [{ time: Date.now(), text }, ...state.log].slice(0, 80) })
}

// ---------- alarme no celular ----------
let actx: AudioContext | null = null
let alarmNodes: { o: OscillatorNode; l: OscillatorNode } | null = null
let alarmTimer: number | undefined

export function unlockAudio() {
  try {
    actx ??= new AudioContext()
    void actx.resume()
  } catch { /* sem áudio */ }
}

export function startAlarm(reason: string, seconds = 8) {
  unlockAudio()
  stopSound()
  if (actx) {
    const o = actx.createOscillator(), g = actx.createGain(), l = actx.createOscillator(), lg = actx.createGain()
    o.type = 'square'; o.frequency.value = 1200; l.frequency.value = 4; lg.gain.value = 500
    l.connect(lg); lg.connect(o.frequency); g.gain.value = 0.25; o.connect(g); g.connect(actx.destination)
    o.start(); l.start(); alarmNodes = { o, l }
  }
  navigator.vibrate?.([400, 200, 400, 200, 400, 200, 400])
  clearTimeout(alarmTimer)
  alarmTimer = window.setTimeout(stopAlarm, seconds * 1000)
  emit({ alarm: reason })
}

function stopSound() {
  if (alarmNodes) { try { alarmNodes.o.stop(); alarmNodes.l.stop() } catch { /* já parado */ } alarmNodes = null }
  navigator.vibrate?.(0)
}

export function stopAlarm() {
  clearTimeout(alarmTimer)
  stopSound()
  emit({ alarm: null })
}

// ---------- conexão ----------
export async function connect(showAll: boolean) {
  unlockAudio()
  if (!bluetoothAvailable) return
  let dev: BluetoothDevice
  try {
    dev = await navigator.bluetooth.requestDevice(
      showAll
        ? { acceptAllDevices: true, optionalServices: OPT }
        : {
            filters: [{ namePrefix: 'iTag' }, { namePrefix: 'ITAG' }, { namePrefix: 'Tag' }, { services: [S.btn] }, { services: [S.alert] }],
            optionalServices: OPT,
          },
    )
  } catch (e) {
    const err = e as DOMException
    if (err.name === 'NotFoundError') { log('Nenhuma tag escolhida.'); return }
    if (err.name === 'SecurityError') emit({ error: 'O navegador bloqueou o Bluetooth nesta janela. Abra o link direto no Chrome.' })
    log('Erro: ' + err.message)
    return
  }
  if (tags.has(dev.id)) { await link(tags.get(dev.id)!); return }
  const t: Internal = {
    id: dev.id, name: dev.name || 'Tag sem nome', connected: false, battery: null, lastSeen: null,
    ringOnPress: true, alertOnDisconnect: true, canBeep: false, hasButton: false,
    dev, wanted: true, chars: {}, presses: 0,
  }
  tags.set(dev.id, t)
  dev.addEventListener('gattserverdisconnected', () => onDisconnect(t))
  emit()
  await link(t)
}

async function getChar(srv: BluetoothRemoteGATTServer, s: number, c: number) {
  try { return await (await srv.getPrimaryService(s)).getCharacteristic(c) } catch { return undefined }
}

const PROPS = ['broadcast', 'read', 'writeWithoutResponse', 'write', 'notify', 'indicate', 'authenticatedSignedWrites', 'reliableWrite', 'writableAuxiliaries'] as const

async function link(t: Internal) {
  try {
    log(`Conectando a ${t.name}…`)
    const srv = await t.dev.gatt!.connect()
    const lines = [`== ${t.name} ==`]
    try {
      for (const s of await srv.getPrimaryServices()) {
        lines.push('Serviço ' + s.uuid)
        try {
          for (const c of await s.getCharacteristics()) {
            const p = PROPS.filter((k) => (c.properties as unknown as Record<string, boolean>)[k]).join(',')
            lines.push(`  ${c.uuid}  [${p}]`)
          }
        } catch { /* sem acesso */ }
      }
    } catch { /* sem lista */ }
    t.chars = {
      alert: await getChar(srv, S.alert, C.level),
      bat: await getChar(srv, S.bat, C.bat),
      btn: await getChar(srv, S.btn, C.btn),
    }
    if (t.chars.btn) {
      await t.chars.btn.startNotifications()
      t.chars.btn.addEventListener('characteristicvaluechanged', () => press(t))
    }
    if (t.chars.bat) {
      try {
        t.battery = (await t.chars.bat.readValue()).getUint8(0)
        await t.chars.bat.startNotifications()
        t.chars.bat.addEventListener('characteristicvaluechanged', (e) => {
          const v = (e.target as BluetoothRemoteGATTCharacteristic).value
          if (v) { t.battery = v.getUint8(0); emit() }
        })
      } catch { /* bateria opcional */ }
    }
    t.connected = true
    t.canBeep = !!t.chars.alert
    t.hasButton = !!t.chars.btn
    t.lastSeen = Date.now()
    emit({ diag: lines.join('\n'), error: null })
    log(`${t.name} conectada`)
  } catch (e) {
    log('Falha ao conectar: ' + (e as Error).message)
    emit()
  }
}

function press(t: Internal) {
  t.lastSeen = Date.now()
  t.presses++
  clearTimeout(t.timer)
  t.timer = window.setTimeout(() => {
    const n = t.presses; t.presses = 0
    if (n >= 2) { log(`${t.name}: clique duplo`); stopAlarm(); return }
    log(`${t.name}: botão apertado`)
    if (state.alarm) stopAlarm()
    else if (t.ringOnPress) { startAlarm(`Botão da ${t.name} apertado`); onNotice?.('info', `Botão da ${t.name} apertado`) }
  }, 450)
  emit()
}

export async function beep(id: string, level: 0 | 1 | 2) {
  const t = tags.get(id)
  if (!t?.chars.alert) return
  const v = new Uint8Array([level])
  try {
    if (t.chars.alert.properties.writeWithoutResponse) await t.chars.alert.writeValueWithoutResponse(v)
    else await t.chars.alert.writeValue(v)
    log(level ? `${t.name}: apitando (${level === 2 ? 'alto' : 'baixo'})` : `${t.name}: apito parado`)
  } catch (e) { log('Erro ao apitar: ' + (e as Error).message) }
}

function onDisconnect(t: Internal) {
  const was = t.connected
  t.connected = false
  emit()
  if (!t.wanted || !was) { log(`${t.name} desconectada`); return }
  log(`${t.name} perdeu a conexão`)
  onNotice?.('warning', `${t.name} perdeu a conexão`)
  if (t.alertOnDisconnect) startAlarm(`${t.name} perdeu a conexão`)
  void retry(t, 1)
}

async function retry(t: Internal, n: number) {
  if (!t.wanted || t.dev.gatt?.connected || n > 20) return
  await new Promise((r) => setTimeout(r, Math.min(15000, 1500 * n)))
  if (!t.wanted || t.dev.gatt?.connected) return
  await link(t)
  if (t.dev.gatt?.connected) {
    log(`${t.name} reconectada`)
    onNotice?.('success', `${t.name} reconectada`)
    if (state.alarm?.includes(t.name)) stopAlarm()
  } else void retry(t, n + 1)
}

export function setOption(id: string, key: 'ringOnPress' | 'alertOnDisconnect', value: boolean) {
  const t = tags.get(id); if (!t) return
  t[key] = value; emit()
}

export function disconnect(id: string) {
  const t = tags.get(id); if (!t) return
  t.wanted = false; t.dev.gatt?.disconnect(); emit()
}

export function reconnect(id: string) {
  const t = tags.get(id); if (!t) return
  t.wanted = true; void link(t)
}

export function remove(id: string) {
  const t = tags.get(id); if (!t) return
  t.wanted = false
  try { t.dev.gatt?.disconnect() } catch { /* já desconectada */ }
  tags.delete(id); emit()
}

// Só para pré-visualização local (VITE_DEMO=1): uma tag de exemplo.
if (import.meta.env.VITE_DEMO) {
  const fake = { id: 'demo', name: 'iTAG', connected: true, battery: 87, lastSeen: Date.now(), ringOnPress: true, alertOnDisconnect: true, canBeep: true, hasButton: true, dev: {} as BluetoothDevice, wanted: true, chars: {}, presses: 0 }
  tags.set('demo', fake)
  state = { ...state, tags: [fake], log: [{ time: Date.now(), text: 'iTAG conectada' }] }
}

/** Lê (sem gravar nada) todas as características legíveis e mostra o valor em hex e texto. */
export async function probe() {
  const t = [...tags.values()].find((x) => x.dev.gatt?.connected)
  if (!t) { log('Conecte uma tag antes de ler os canais.'); return }
  const out = [`== Leitura dos canais (${t.name}) ==`, `ID desta tag neste navegador: ${t.dev.id}`]
  try {
    const srv = t.dev.gatt!
    for (const s of await srv.getPrimaryServices()) {
      for (const c of await s.getCharacteristics()) {
        if (!c.properties.read) continue
        try {
          const v = await c.readValue()
          const bytes = [...new Uint8Array(v.buffer)]
          const hex = bytes.map((b) => b.toString(16).padStart(2, '0')).join(' ')
          const txt = bytes.map((b) => (b >= 32 && b < 127 ? String.fromCharCode(b) : '.')).join('')
          out.push(`${c.uuid.slice(4, 8)}  ${bytes.length}B  hex: ${hex || '(vazio)'}  texto: ${txt}`)
        } catch (e) { out.push(`${c.uuid.slice(4, 8)}  erro: ${(e as Error).message}`) }
      }
    }
  } catch (e) { out.push('Falha: ' + (e as Error).message) }
  emit({ diag: state.diag + '\n\n' + out.join('\n') })
  log('Canais lidos. Veja o diagnóstico.')
}

export function clearLog() { emit({ log: [] }) }
