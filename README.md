# Thermal Hunter AI (v1.1 — Kotlin Nativo)

Copiloto offline-first de voo livre para Samsung Galaxy S25 Ultra.

## Novidades da v1.1
- McCready simplificado no motor local (`LocalFlightEngine.kt`) para orientar saída/permanência em térmicas no XC.
- Auto-zoom automático no Radar Térmico (`ThermalRadarView.kt`): 400m em centralização, 2km em busca local e 10km em transição XC.
- Modo Sombra refinado: oculta seta vermelha e dicas táticas, mantendo alertas urgentes de segurança.

## Como compilar o APK no GitHub (R$ 0,00, sem Android Studio)

1. Crie um repositório no GitHub chamado `thermal-hunter-ai`.
2. Suba todos os arquivos desta pasta mantendo a estrutura (incluindo `.github/workflows/build-apk.yml`).
3. Abra a aba **Actions** no seu repositório no GitHub.
4. Aguarde o workflow **Build Thermal Hunter AI APK** ficar verde (~1 a 2 minutos).
5. Clique no build verde -> role até **Artifacts** -> baixe **ThermalHunterAI-v1.1-debug** (descompacte e instale o `app-debug.apk` no seu Galaxy S25 Ultra).
