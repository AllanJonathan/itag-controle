# iTag Controle

Controle próprio para tags Bluetooth iTag genéricas, sem o app iSearching.

## Versão web (teste rápido)
Abra no Chrome do Android: https://allanjonathan.github.io/itag-controle/

Código em `web/` (React 19 + Tailwind v4 + [Liquid Glass UI](https://liquidglass.onemorethink.dev), MIT, copiado sem alterações em `web/src/components/liquid-glass/`).
Para publicar uma mudança: `cd web && npm install && npm run build` (gera `index.html` e `assets/` na raiz) e faça commit.

## App Android
Pasta `android/` (Kotlin + Jetpack Compose).

- **Baixar o APK:** página de Releases → `itag-controle.apk` (gerado automaticamente a cada mudança em `android/`).
- **Abrir no Android Studio:** File → Open → pasta `android`.

Funções: apitar a tag, botão da tag toca o celular (clique duplo para), alarme ao desconectar com reconexão automática, alarme por distância (sinal), último local no mapa, várias tags, aviso de bateria fraca. Funciona em segundo plano.

## Protocolo da tag (iTAG)
| Serviço | Característica | Uso |
|---|---|---|
| 0x1802 | 0x2A06 | Apito: 0 parar, 1 baixo, 2 alto |
| 0xFFE0 | 0xFFE1 | Botão (notify) |
| 0x180F | 0x2A19 | Bateria % (read, notify) |
| 0xFFE0 | 0xFFE2–0xFFE7 | Configurações do fabricante (sem documentação) |
