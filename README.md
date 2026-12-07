# Vokanta — sintetizador vocal UTAU para Android

Vokanta é um sintetizador vocal concatenativo compatível com voicebanks UTAU (CV / VCV / CVVC / ARPAsing),
inspirado no [OpenUtau](https://github.com/stakira/OpenUtau), com interface própria pensada para toque.
O aplicativo usa os samples reais do voicebank: lê o `oto.ini`, escolhe os aliases com phonemizers portados
do OpenUtau, muda o pitch/duração de cada sample (resampler PSOLA) e une os trechos com crossfade (wavtool).

## Estrutura

| Módulo | Conteúdo |
|---|---|
| `core/` (Kotlin/JVM, sem dependência de Android) | todo o motor: voicebanks, phonemizers, resampler, wavtool, renderizador, projetos |
| `core/.../voicebank` | **VoicebankManager / OtoParser**: `VoicebankLoader` (character.txt, character.yaml, prefix.map, oto.ini recursivo, `#Charset:`, Shift_JIS/UTF-8, wav ausente, NFD), `ZipArchive` (nomes Shift_JIS), `VoicebankInstaller` (ZIP com `install.txt`, pastas), `Voicebank.tryGetMappedOto` (subbanks por cor e faixa de pitch) |
| `core/.../phonemizer` | **Phonemizer**: API, `PhonemizerRunner`, JA CV, JA VCV, JA CVVC, EN Arpasing (CMUdict), EN ARPA+ (`SyllableBasedPhonemizer` + `ArpasingPlusPhonemizer`), Default, G2P (dicionário compacto + rede neural RNN-T do OpenUtau avaliada em Kotlin), detector do sistema fonético |
| `core/.../audio` | **Resampler / AudioEngine**: `WavIO` (8/16/24/32-bit, float; escrita 16/24-bit), `Resample` (44.1↔48 kHz), `.frq` UTAU, YIN, `SampleBank` (cache LRU sob demanda), `PsolaResampler` |
| `core/.../render` | **Renderer / Wavtool**: `RenderPlanner` (timing de fonemas), `RenderEngine` (curva de pitch, itens do resampler, caches por item e por frase, mix), `Wavtool` |
| `core/.../project` | **ProjectManager**: modelo com várias faixas (`Track`: voz, phonemizer, notas, curvas, volume, mudo/solo), formato `.vokanta` v2 (JSON, abre também v1), importação UST (pitch Mode1/Mode2), USTX (pontos de pitch e curva PITD), VSQX (VOCALOID3/4: notas, andamento, PIT/PBS → curva de pitch) e MIDI; faixas de áudio WAV |
| `app/` (Android, Kotlin, framework puro) | **UserInterface / PianoRoll**: tela inicial, biblioteca de vozes, editor (painel de faixas com voz/phonemizer/mudo/solo/volume por faixa, piano roll por toque, faixa de curvas, painel de propriedades, editor de fonemas), reprodução (AudioTrack), configurações |
| `buildSrc/` | empacotamento do APK sem Android Gradle Plugin (manifesto binário, resources.arsc, assinatura apksig v2) |
| `testing/androidx-test-monitor` | build local (só para testes) do androidx.test:monitor exigido pelo Robolectric |

## Licenças e créditos

A origem e a licença de cada componente (código portado, dados, bibliotecas, ferramentas), os avisos de copyright
exigidos e as pendências estão em [`LICENCAS_E_CREDITOS.txt`](LICENCAS_E_CREDITOS.txt); os textos completos das licenças
ficam em [`LICENSES/`](LICENSES/). O mesmo arquivo vai dentro do app (Configurações > Licenças e créditos).
O código original do Vokanta ainda não tem licença definida (todos os direitos reservados).

## Componentes reutilizados do OpenUtau (licença MIT, "Copyright (c) 2014 StAkira")

Portados para Kotlin a partir do código-fonte (não apenas da documentação):

- `Classic/VoicebankLoader.cs`, `Classic/VoiceBank.cs`, `Classic/ClassicSinger.cs` (leitura e mapeamento de aliases/subbanks);
- `Api/Phonemizer.cs`, `Api/PhonemizerRunner.cs` (agrupamento de notas, vizinhos, *end pushback*);
- `Plugin.Builtin/JapaneseVCVPhonemizer.cs` (JA VCV), `JapaneseCVVCPhonemizer.cs` (JA CVVC),
  `SyllableBasedPhonemizer.cs` + `ArpasingPlusPhonemizer.cs` (EN ARPA+, autor Cadlaxa, com fallbacks, `arpasing.yaml` e alternativas automáticas),
  `ArpasingPhonemizer.cs` + `PhonemeBasedPhonemizer.cs` + `LatinDiphonePhonemizer.cs` (EN ARPA), `DefaultPhonemizer.cs`;
- `Ustx/UPhoneme.cs` (duração, preutterance/overlap automáticos, envelope de crossfade);
- `Classic/ResamplerItem.cs` (offset puxado, *skip over*, duração requerida, amostragem do pitch);
- `Render/Worldline.cs` (regras de esticamento consoante/vogal e ganho automático "P");
- `Render/RenderPhrase.cs` (curva de pitch: notas, vibrato, pontos de pitch, PITD), `Ustx/UNote.cs` (vibrato);
- `Classic/SharpWavtool.cs` (concatenação, envelopes e alinhamento de fase "convergence");
- dicionários e modelos G2P de `G2p/Data/g2p-arpabet.zip` e `g2p-arpabet-plus.zip` (CMUdict, licença BSD da CMU); os pesos ONNX são lidos
  por um decodificador protobuf próprio e a rede (LSTMs + camada conjunta) é avaliada em Kotlin — validado contra o onnxruntime;
- fixtures de teste `OpenUtau.Test/Files/{ja_cv,ja_vcv,ja_cvvc,en_arpa}` (apenas oto.ini/character, sem áudio) e os casos de
  `JaVcvTest`, `JaCvvcTest`, `EnArpaTest`, `EnArpaPlusTest` (fixture `en_arpa-plus`) — os testes portados produzem exatamente os aliases esperados pelo OpenUtau.

O OpenUtau não tem uma classe "JA CV": bancos CV são cantados com o Default ou com o JA VCV, que cai do `"a か"` para `"か"`.
O `JapaneseCVPhonemizer` torna esse comportamento explícito (`"- CV"` no início de frase, `"* V"` para vogal após vogal,
quando o banco tem esse alias, como o Kasane Teto 単独音).

## Motor de síntese

1. notas → `PhonemizerRunner` (+ conversão romaji→kana para phonemizers JA quando o banco não tem o alias romaji);
2. fonemas → aliases → `oto.ini` (offset, consonant, cutoff, preutterance, overlap) → `RenderPlanner` ajusta
   preutter/overlap como o OpenUtau e cria o envelope de crossfade;
3. frases (sequências sem pausa) → curva de pitch a cada 5 ticks (portamento automático 80/-40, vibrato, PITD);
4. `PsolaResampler`: a região fixa (consoante) é escalada pela velocity, o restante é esticado até a duração pedida
   (nunca comprimido), o pitch segue a curva com TD-PSOLA sincronizado às marcas de pitch do sample (f0 do `.frq`
   do banco ou YIN) — o timbre/formantes é preservado, não é simples mudança de velocidade. Suporta modulação,
   gênero (formantes), respiração, volume e normalização automática;
5. `Wavtool`: posiciona cada segmento em `posição − preutterance`, aplica o envelope, soma as sobreposições e
   alinha a fase da fundamental entre segmentos;
6. mix das frases de cada faixa com curva de dinâmica (DYN) e volume da faixa; mix das faixas audíveis (mudo/solo); exportação WAV PCM 16/24-bit, 44.1/48 kHz.

Caches: análise de cada WAV (LRU por memória, f0 do YIN persistido no cache do app), saída de cada item do resampler
e de cada frase (hash dos parâmetros) — editar uma nota re-renderiza só a frase afetada.

Memória: cada frase é somada num único buffer da música assim que é renderizada (`MixBuffer`), em vez de um buffer por faixa;
os caches ocupam uma fração do heap do aparelho (`RenderEngine.heapShare`) e são esvaziados quando o Android pede memória;
o histórico de desfazer guarda cópias JSON compactas e comprimidas com limite de memória; a exportação WAV converte
a taxa de amostragem em fluxo, sem copiar a música. `LargeProjectTest` (8 faixas × 800 notas, 5 min) roda com heap de 256 MB.

## Idiomas da interface

Português (Brasil), English, 日本語, 简体中文, 한국어, Español, 繁體中文, Русский, Français, Deutsch, Bahasa Indonesia, Italiano, Polski e ไทย.
Traduções em `app/src/main/resources/com/vokanta/app/i18n/<código>.txt`; `I18nTest` verifica chaves, marcadores `%d` e que o texto está traduzido,
e `MobileUiTest.everyLanguageRenders` abre as telas em cada idioma (capturas em `app/build/screenshots/lang-*`).

## Build

Pré-requisitos: JDK 21, Gradle 8.14, `git`, `curl`.

```bash
tools/fetch-build-tools.sh          # android.jar (API 34) e r8lib.jar (D8 oficial do Google)
LC_ALL=C.UTF-8 gradle :core:test    # testes do motor
LC_ALL=C.UTF-8 gradle :app:assembleApk
# APK: app/build/outputs/apk/vokanta-0.1.0.apk
tools/fetch-test-deps.sh && LC_ALL=C.UTF-8 gradle :app:test   # testes de UI com Robolectric (Android 16 / SDK 36)
LC_ALL=C.UTF-8 gradle :app:verifyAab   # App Bundle para o Google Play + verificação
# AAB: app/build/outputs/bundle/vokanta-<versão>.aab
```

### Google Play (App Bundle, API 36)

O app mira o Android 16 (`targetSdk 36`): desenha de ponta a ponta (edge-to-edge) com espaçamento pelas barras do
sistema, recorte da câmera e teclado, e usa `OnBackInvokedCallback` para o gesto de voltar (voltar preditivo).

`:app:bundleAab` gera o `.aab` com o mesmo manifesto, recursos, dex e recursos Java do APK: o manifesto e a tabela de
recursos são gravados no formato protobuf do aapt2 (`buildSrc/AabPackager.kt`) e o bundle é assinado com a **chave de
upload** via `jarsigner`. `:app:verifyAab` decodifica o bundle com os esquemas oficiais (`Resources.proto` do aapt2 e
`config.proto` do bundletool, em `buildSrc/src/main/resources/proto`) e confere tudo contra o APK.
O workflow `.github/workflows/android-bundle.yml` também roda o `bundletool validate`/`build-apks` do Google e abre o app
num emulador Android 16.

Chave de upload: `-Pvokanta.uploadKeystore=arquivo.p12` + `-Pvokanta.uploadKeystorePassword=...` (ou `VOKANTA_UPLOAD_PASSWORD`).
Sem isso, `~/.vokanta/vokanta-upload.p12` é criada no primeiro uso, com a senha em `~/.vokanta/vokanta-upload.password`.
Guarde arquivo e senha: toda atualização enviada ao Play precisa da mesma chave de upload (se ela se perder, o Play
permite pedir a troca da chave de upload; a chave de assinatura do app fica com o Google, via Play App Signing).

Por que sem Android Gradle Plugin: no ambiente de desenvolvimento o host de download do Android SDK/Google Maven
estava bloqueado. O APK é montado por `buildSrc/ApkPackager.kt`: Kotlin compilado contra `android.jar`, D8 oficial,
`AndroidManifest.xml` binário e `resources.arsc` gerados por código próprio, alinhamento de entradas *stored* e
assinatura APK v2 com `apksig` (Maven Central). A chave de assinatura é criada em `~/.vokanta/vokanta-signing.p12`
(ou `-Pvokanta.keystore=... -Pvokanta.keystorePassword=...`).

Teste ponta a ponta com um voicebank real (não incluído no repositório):
`VOKANTA_REAL_VOICEBANK_ZIP=/caminho/banco.zip LC_ALL=C.UTF-8 gradle :core:test` — importa o ZIP, detecta o sistema
fonético, canta uma melodia, confere o pitch de cada nota e grava `core/build/real-voicebank-e2e.wav`.

## Limitações conhecidas (versão 0.1.0)

- Resampler: PSOLA no domínio do tempo. Não há vocoder WORLD/worldline nem resamplers externos (`.exe`) do UTAU;
  flags de resampler além de gênero/respiração/volume/peak não são interpretadas.
- Phonemizers implementados: JA CV, JA VCV, JA CVVC, EN Arpasing, EN ARPA+ e Default. O "JA VCV & CVVC" (presamp.ini),
  os demais idiomas do OpenUtau, DiffSinger/ENUNU/Voicevox não foram portados.
- EN ARPA+: a migração de versões do `arpasing.yaml` e a observação de alterações no arquivo não foram portadas (o arquivo
  do voicebank é lido ao carregar a voz). Letras com maiúsculas são consultadas em minúsculas no dicionário.
- Edição de pitch: pontos por nota (toque duplo cria, arrastar move, toque duplo no ponto exclui) e desenho à mão (curva PITD).
- VSQX: só o primeiro andamento é usado (a UI não tem mudanças de andamento); partes WAV do VSQX não são importadas (o áudio não está no arquivo).
- Sem mudança de andamento no meio da música (o motor suporta, a UI não). Mixagem em mono (sem pan por faixa).
- Mod+ (`.frq` aplicado à curva de pitch), curvas de tensão/voicing e expressões personalizadas não implementadas.
- Importação USTX lê andamento inicial, compasso, faixas, notas, vibrato, pontos de pitch e overrides (o cantor de cada faixa não é mapeado; escolha a voz no painel de faixas).
- O APK não foi executado em um aparelho/emulador real neste ambiente (sem imagens do emulador); a UI foi
  exercitada com Robolectric (framework Android real na JVM) e o APK foi validado estruturalmente.
- Voicebanks de terceiros não são distribuídos; o banco usado na validação (Kasane Teto 単独音) proíbe redistribuição.
