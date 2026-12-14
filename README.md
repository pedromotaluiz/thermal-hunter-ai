# Thermal Hunter AI v1.2 — Projeto Nativo Android (Kotlin)

## Novidades da v1.2
1. **Importação do Pacote Regional (`.json`)**: botão `IMPORTAR PACOTE REGIONAL (.JSON)` na tela inicial carrega `pacote_termicas_regional.json` (gerado pelo Extrator Python de Sombrio/XCBrasil) direto para o radar offline do S25 Ultra.
2. **Exportação do Diário de Aprendizado (`.json`)**: botão `EXPORTAR DIÁRIO DE APRENDIZADO (.JSON)` salva o arquivo consolidado diretamente na pasta `Downloads` do celular.
3. **Seleção múltipla no Modo Aprendizado**: permite selecionar vários arquivos `.igc` de uma só vez.
4. **Correção visual no Galaxy S25 Ultra**: botões ajustados com altura flexível (`wrap_content` + `minHeight`) para evitar qualquer corte de texto.

## Como gerar o APK pelo GitHub Actions
1. Suba todos os arquivos desta pasta para o seu repositório no GitHub.
2. Na aba **Actions**, aguarde o workflow **Build Thermal Hunter AI v1.2 APK** ficar verde.
3. Baixe o artefato **ThermalHunterAI-v1.2-debug** e instale o `app-debug.apk` no seu Galaxy S25 Ultra.
