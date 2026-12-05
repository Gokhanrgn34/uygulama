# Uygulama Atölyesi

Ne istediğinizi yazın, yapay zeka proje dosyalarını üretsin.

## APK
Actions sekmesi > en son "APK" çalışması > Artifacts > UygulamaAtolyesi-apk.

## Yapay zeka seçenekleri
- **Gemini**: aistudio.google.com anahtarı. Ücretsiz katman kotalıdır.
- **Ollama**: kendi bilgisayarınızda, ücretsiz ve kotasız. Telefon ve bilgisayar aynı Wi-Fi ağında olmalı.

### Ollama kurulumu (Windows)
1. ollama.com adresinden kurun.
2. `ollama pull qwen2.5-coder:7b`
3. Ortam değişkenleri: `OLLAMA_HOST=0.0.0.0` ve `OLLAMA_ORIGINS=https://appassets.androidplatform.net`
4. Ollama'yı kapatıp yeniden açın. Güvenlik duvarında yalnızca özel (ev) ağa izin verin.
5. Uygulamada adres olarak `http://BILGISAYAR-IP:11434` yazın (IP için `ipconfig`).

Ortak ağlarda Ollama'yı dışarı açmayın; parola koruması yoktur.
