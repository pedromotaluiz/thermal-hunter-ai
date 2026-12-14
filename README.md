# Thermal Hunter AI v1.2 — Projeto Nativo Android (Kotlin)

## Correções aplicadas nesta revisão
- Corrigidas as quebras de linha escapadas (`\n`) e a expressão regular de data (`[^0-9]`) nos arquivos `.kt` que impediam o `compileDebugKotlin` no GitHub Actions.
- Como o arquivo `.github/workflows/build-apk.yml` já está configurado no seu repositório, basta arrastar a pasta `app` desta entrega para o GitHub e fazer o commit.
