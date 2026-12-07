# Auditoria de licenças e riscos jurídicos — Vokanta 0.9.0

Data: 07/12/2026. Registro completo de componentes, autores, licenças e avisos:
[`LICENCAS_E_CREDITOS.txt`](../LICENCAS_E_CREDITOS.txt). Este documento resume o que foi verificado, o que
foi corrigido e o que continua pendente. Não é parecer jurídico.

## Verificações feitas

| Item | Como foi verificado | Resultado |
|---|---|---|
| Código portado do OpenUtau | clone do repositório oficial (commit `ca5096d`), `LICENSE.txt` e cabeçalhos dos arquivos de origem | MIT, "Copyright (c) 2014 StAkira"; autores citados nos arquivos: Cadlaxa (EN ARPA+), TUBS (JA CVVC) |
| Dados G2P/CMUdict incluídos no app (7 arquivos) | comparação byte a byte com `g2p-arpabet.zip`, `g2p-arpabet-plus.zip` e `arpasing.template.yaml` do OpenUtau | idênticos; CMUdict mantém o cabeçalho de licença da CMU |
| Bibliotecas incluídas no app | `gradle :app:dependencies --configuration runtimeClasspath` + POMs | kotlin-stdlib 2.1.21, annotations 13.0, SnakeYAML 2.3: Apache-2.0 |
| Código de terceiros dentro da kotlin-stdlib | `license/README.md` do Kotlin v2.1.21 | GWT e Guava (Apache-2.0), ThreeTen BP (BSD-3, aviso obrigatório), Boost (BSL-1.0) |
| Ferramentas de build e teste | arquivo LICENSE do r8lib.jar, POMs, cabeçalhos dos .proto | D8/R8 BSD-3; apksig, Wire, Okio, Gradle, Kotlin: Apache-2.0; Robolectric MIT; JUnit EPL-1.0 |
| Conteúdo do APK/AAB | listagem dos arquivos do pacote | só código, dados G2P, traduções, ícone e o arquivo de licenças; nenhuma permissão, rede, anúncio ou biblioteca nativa |
| Histórico do git | busca por áudio, zip, voicebanks e "Teto" em todos os commits | nenhum arquivo de voicebank ou áudio de terceiros |
| Ícones e arte | origem no histórico de desenvolvimento | ícone desenhado por código; ícones vetoriais originais; nenhuma fonte embutida |
| Voicebank usado nos testes locais (Kasane Teto) | `readme.txt` e `使用許諾条件.txt` do próprio voicebank | só uso não comercial; uso comercial exige licença separada (Crypton/piapro); redistribuição proibida |
| Marcas | uso dos nomes no app e na documentação | uso apenas descritivo; aviso de não afiliação adicionado |
| Nome "Vokanta" | buscas na web e em lojas de apps | nenhum uso encontrado; busca formal de marca pendente |
| Políticas da Google Play | API alvo, formato, permissões, pagamentos, metadados | API 36 e AAB conformes; ver pendências |

## Correções feitas

1. **Avisos de licença dentro do app.** As licenças MIT, BSD e Apache exigem que os avisos acompanhem o
   app distribuído; antes só havia um resumo. Agora `LICENCAS_E_CREDITOS.txt`, com todos os textos completos,
   vai dentro do APK/AAB e aparece em Configurações > Licenças e créditos. Um teste (`LegalNoticesTest`)
   falha se algum aviso ou componente sumir.
2. **Aviso de copyright do OpenUtau corrigido** para o texto exato ("Copyright (c) 2014 StAkira") e
   endereço oficial do repositório (`github.com/stakira/OpenUtau`).
3. **Avisos que faltavam:** CMUdict (CMU), ThreeTen BP e Boost (dentro da kotlin-stdlib), R8.
4. **Pasta `LICENSES/`** com o texto completo de cada licença.
5. **Aviso de não afiliação** (UTAU, OpenUtau, Yamaha/VOCALOID, autores de voicebanks) na tela Sobre.
6. **Slogan** mudou de "Sintetizador vocal UTAU" para "Sintetizador vocal compatível com voicebanks UTAU",
   nos 14 idiomas, para não sugerir que o app é o UTAU oficial.
7. **Termos dos voicebanks:** a biblioteca agora mostra o readme/termos de uso do autor de cada voicebank
   (inclusive arquivos em UTF-16, como os da Teto), com um aviso de que o voicebank pertence ao autor.
8. **android.jar:** o script de build usa o SDK oficial do Android quando instalado, e o GitHub Actions usa o
   SDK oficial (sem aceitar licenças em nome do usuário). O espelho de terceiros fica só para desenvolvimento.
9. **Rascunho da política de privacidade** em `docs/POLITICA_DE_PRIVACIDADE.md`.
10. **Renomeação para Vokanta** (pacote `com.vokanta.app`, arquivos `.vokanta`; projetos `.vocab` antigos
    continuam abrindo) e nova chave de upload.

## Pendências (resolver antes de publicar)

| # | Pendência | Tipo |
|---|---|---|
| 1 | Busca formal da marca "Vokanta" (INPI, USPTO, EUIPO, WIPO), classes 9 e 42 | jurídico |
| 2 | Escolher a licença do código próprio e indicar o titular | decisão do responsável |
| 3 | Compilar a versão final com o android.jar do SDK oficial (aceitando você mesmo o contrato do SDK) | técnico |
| 4 | Publicar a política de privacidade (preencher contato) | Google Play |
| 5 | Confirmar com o OpenUtau a origem do dicionário ARPAbet-plus e a licença dos modelos G2P (hoje sob o MIT do repositório) | verificação |
| 6 | Não usar Kasane Teto (ou outros voicebanks) em capturas, vídeos ou textos da loja sem autorização | jurídico |
| 7 | Doações só pelo faturamento do Google Play; nada de links de pagamento externos no app | Google Play |
| 8 | Conferir as licenças das ações do GitHub Actions e da Hamcrest (não vão no app) | verificação |
| 9 | Opcional: proteção autoral do código feito com auxílio de IA; interoperabilidade com .vsqx; patentes de PSOLA (provavelmente expiradas) | jurídico |
