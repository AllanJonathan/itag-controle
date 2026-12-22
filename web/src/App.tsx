import { useEffect, useState } from 'react'
import { GlassButton, GlassButtonGroup, GlassButtonGroupItem, GlassButtonGroupSeparator, GlassCard } from '@/components/liquid-glass'
import { Switch } from '@/components/liquid-glass/controls/Switch'
import { GlassToaster, toast } from '@/components/liquid-glass/glass-toast'
import {
  beep, bluetoothAvailable, clearLog, connect, disconnect, reconnect, remove,
  probe, setNotice, setOption, stopAlarm, unlockAudio, useBle, type TagView,
} from './ble'

const BRICK = '#e0462b'
const fmt = (t: number) => new Date(t).toLocaleTimeString('pt-BR')

/** Fundo de cores chapadas que o vidro desfoca e curva. Rola junto com a página. */
function Wallpaper() {
  return (
    <div aria-hidden className="pointer-events-none absolute inset-0 overflow-hidden bg-[#1f8a8a]">
      <div className="absolute inset-x-0 top-0 h-[600px] bg-[#e0462b]" />
      <div className="absolute inset-x-0 top-[600px] h-[260px] bg-[#f2a33a]" />
      <span className="absolute -top-40 right-[-52%] size-[420px] rounded-full bg-[#ffd166] sm:right-[-14%]" />
      <span className="absolute top-[470px] left-[-35%] size-[360px] rounded-full bg-[#15120f] sm:left-[-10%]" />
      <span className="absolute top-[820px] right-[-25%] size-[340px] rounded-full bg-white" />
      <span className="absolute top-[1150px] left-[-20%] size-[300px] rounded-full bg-[#5b4bb7]" />
    </div>
  )
}

function Dot({ on }: { on: boolean }) {
  return <span className="inline-block size-2.5 rounded-full" style={{ background: on ? '#2fbf71' : '#f2a33a' }} />
}

function TagCard({ t }: { t: TagView }) {
  return (
    <GlassCard className="flex flex-col gap-4 p-5 sm:p-6">
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <h2 className="truncate text-[28px] leading-none font-extrabold tracking-[-0.02em]">{t.name}</h2>
          <p className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1 text-[14px] opacity-70">
            <span className="flex items-center gap-1.5"><Dot on={t.connected} />{t.connected ? 'Conectada' : 'Desconectada'}</span>
            {t.battery != null && <span>Bateria {t.battery}%</span>}
            {t.lastSeen && <span>Vista às {fmt(t.lastSeen)}</span>}
          </p>
        </div>
      </div>

      {t.canBeep || !t.connected ? (
        <GlassButtonGroup aria-label={`Apito da ${t.name}`} size="lg" disabled={!t.connected} className="self-start bg-[#e0462b] text-white">
          <GlassButtonGroupItem onClick={() => beep(t.id, 2)}>Apitar</GlassButtonGroupItem>
          <GlassButtonGroupSeparator />
          <GlassButtonGroupItem onClick={() => beep(t.id, 1)}>Baixo</GlassButtonGroupItem>
          <GlassButtonGroupSeparator />
          <GlassButtonGroupItem onClick={() => beep(t.id, 0)}>Parar</GlassButtonGroupItem>
        </GlassButtonGroup>
      ) : (
        <p className="text-[14px] opacity-70">Esta tag não oferece o apito.</p>
      )}

      <div className="flex flex-col gap-3">
        <Switch
          label="Celular toca quando aperto o botão"
          description={t.hasButton || !t.connected ? 'Clique duplo na tag para o alarme' : 'Esta tag não avisa o botão'}
          color={BRICK}
          checked={t.ringOnPress}
          onChange={(v) => setOption(t.id, 'ringOnPress', v)}
        />
        <Switch
          label="Alarme quando desconecta"
          description="Tenta reconectar sozinho"
          color={BRICK}
          checked={t.alertOnDisconnect}
          onChange={(v) => setOption(t.id, 'alertOnDisconnect', v)}
        />
      </div>

      <div className="flex flex-wrap gap-2">
        {t.connected
          ? <GlassButton size="md" onClick={() => disconnect(t.id)}>Desconectar</GlassButton>
          : <GlassButton size="md" onClick={() => reconnect(t.id)}>Reconectar</GlassButton>}
        <GlassButton size="md" onClick={() => remove(t.id)}>Remover</GlassButton>
      </div>
    </GlassCard>
  )
}

export default function App() {
  const s = useBle()
  const [copied, setCopied] = useState(false)

  useEffect(() => {
    setNotice((kind, text) => toast[kind](text))
    return () => setNotice(null)
  }, [])

  const copyDiag = async () => {
    try {
      await navigator.clipboard.writeText(s.diag + '\n\nEventos:\n' + s.log.map((l) => `${fmt(l.time)} ${l.text}`).join('\n'))
      setCopied(true); setTimeout(() => setCopied(false), 1800)
    } catch { toast.error('Não foi possível copiar') }
  }

  const on = s.tags.filter((t) => t.connected).length

  return (
    <div className="relative min-h-screen overflow-hidden" onPointerDown={unlockAudio}>
      <Wallpaper />
      <GlassToaster />

      <main className="relative mx-auto flex max-w-[640px] flex-col gap-3 px-4 pt-10 pb-16 sm:pt-16">
        <header className="mb-4 text-white">
          <p className="text-[15px] font-semibold opacity-85">iTag Controle · versão web</p>
          <h1 className="mt-1 text-[52px] leading-[1.02] font-extrabold tracking-[-0.03em] sm:text-[64px]">Suas tags,<br />sem o iSearching</h1>
          <p className="mt-3 max-w-[46ch] text-[16px] opacity-90">
            {s.tags.length === 0
              ? 'Aperte o botão da tag para ela acordar e toque em Conectar.'
              : `${on} de ${s.tags.length} tag(s) conectada(s).`}
          </p>
          <div className="mt-6 flex flex-wrap gap-2">
            <GlassButton size="lg" material="tinted" className="bg-[#15120f] text-white" disabled={!bluetoothAvailable} onClick={() => connect(false)}>
              Conectar tag
            </GlassButton>
            <GlassButton size="lg" disabled={!bluetoothAvailable} onClick={() => connect(true)}>
              Mostrar todos
            </GlassButton>
          </div>
        </header>

        {(!bluetoothAvailable || s.error) && (
          <GlassCard className="p-5">
            <p className="text-[17px] font-bold">Bluetooth indisponível</p>
            <p className="mt-1 text-[15px] opacity-75">
              {s.error ?? 'Abra esta página no Chrome do Android ou no Chrome/Edge do computador. No iPhone não funciona.'}
            </p>
          </GlassCard>
        )}

        {s.alarm && (
          <GlassCard material="tinted" className="flex flex-wrap items-center justify-between gap-3 bg-[#e0462b] p-5 text-white">
            <div>
              <p className="text-[13px] font-semibold opacity-80">Alarme</p>
              <p className="text-[20px] font-bold">{s.alarm}</p>
            </div>
            <GlassButton size="lg" material="tinted" className="bg-white text-[#e0462b]" onClick={stopAlarm}>Parar alarme</GlassButton>
          </GlassCard>
        )}

        {s.tags.map((t) => <TagCard key={t.id} t={t} />)}

        <section className="mt-3 rounded-[28px] bg-white/90 p-5 text-[#15120f] shadow-sm dark:bg-[#1b1a20]/92 dark:text-[#f7f5f2]">
          <div className="flex items-center justify-between gap-3">
            <h2 className="text-[22px] font-bold">Eventos</h2>
            {s.log.length > 0 && <GlassButton size="sm" onClick={clearLog}>Limpar</GlassButton>}
          </div>
          {s.log.length === 0
            ? <p className="mt-2 text-[15px] opacity-60">Nada por enquanto.</p>
            : (
              <ul className="mt-2 max-h-80 divide-y divide-current/10 overflow-auto text-[14px]">
                {s.log.map((l, i) => (
                  <li key={i} className="flex gap-3 py-2">
                    <time className="w-[70px] shrink-0 tabular-nums opacity-55">{fmt(l.time)}</time>
                    <span>{l.text}</span>
                  </li>
                ))}
              </ul>
            )}
        </section>

        <details className="rounded-[28px] bg-white/90 p-5 text-[#15120f] dark:bg-[#1b1a20]/92 dark:text-[#f7f5f2]">
          <summary className="cursor-pointer text-[17px] font-bold">Diagnóstico Bluetooth</summary>
          <p className="mt-2 text-[14px] opacity-70">Serviços que a tag oferece. Útil para depurar o app Android.</p>
          <pre className="mt-3 overflow-x-auto text-[12px] whitespace-pre-wrap opacity-80">{s.diag || 'Conecte uma tag para listar.'}</pre>
          <div className="mt-3 flex flex-wrap gap-2">
            <GlassButton size="sm" onClick={probe}>Ler canais da tag</GlassButton>
            <GlassButton size="sm" onClick={copyDiag}>{copied ? 'Copiado' : 'Copiar diagnóstico'}</GlassButton>
          </div>
        </details>

        <p className="mt-4 self-center rounded-full bg-black/55 px-4 py-2 text-center text-[13px] text-white">
          Prefere rodar em segundo plano? Baixe o <a className="underline" href="https://github.com/AllanJonathan/itag-controle/releases/download/apk/itag-controle.apk">app Android</a>.
        </p>
      </main>
    </div>
  )
}
