# Thermal Hunter AI v1.4 (Corrigido) — Google Maps de Pouso/Goal + Auto-Aprendizado

## Correção aplicada nesta entrega
- Corrigida a checagem nula (`reqGlide != null`) na linha 282 de `HudActivity.kt` que gerava erro no `compileDebugKotlin`.
- Como o arquivo `.github/workflows/build-apk.yml` já está configurado no repositório, basta extrair e subir a pasta `app` e os arquivos raiz para o GitHub.
