# SPOOK SERVER

Servidor local que roda **dentro** do Android. O celular e o servidor e o banco:
SQLite no aparelho, sem Google Drive, sem rclone e sem notebook no meio. O
Arch, o Poco e o Oracle so entram como **clientes** (Socket.IO ou REST), pelo
Tailscale.

```
:core   Kotlin/JVM puro - Engine.IO v4 + Socket.IO v5, Hub, Store (SQLite), HubServer.
        Zero dependencias de Android. Roda no Arch e nos testes.
:app    Casca Android - foreground service, boot, SQLite do Android, UI Compose.
        Depende do :core.
```

## Por que dois modulos

O `:core` nao importa nada de Android, entao o mesmo codigo que roda dentro do
foreground service roda no Arch, nos testes, com o mesmo comportamento. E o
contrato do app (Socket.IO) fica testado contra o **jar real** que o celular
usa (`io.socket:socket.io-client:2.1.0`), nao contra um mock.

## O que depende do que

| Precisa | Nao funciona no Android | Substituido por |
|---|---|---|
| `org.xerial:sqlite-jdbc` | sim | `AndroidStore` (`android.database.sqlite`) |
| `ch.qos.logback-classic` | nao e binding valido | `Registro` (Logcat + buffer p/ a tela) |

As duas sao excluidas do classpath do `:app` (ver `app/build.gradle.kts`), senao
o D8 tentaria dexar `java.sql`.

Os dois bancos tem **o mesmo schema** -- um arquivo do :core abre no app e vice versa.

## Compilar

```bash
./gradlew :core:test          # 65 testes (protocolo + interoperabilidade real + REST + dialeto)
./gradlew :app:assembleDebug  # app/build/outputs/apk/debug/app-debug.apk
```

| Suite | Testes | O que trava |
|---|---|---|
| `ProtocolTest` | 9 | framing Engine.IO v4 / Socket.IO v5 |
| `InteropAppClientTest` | 13 | cliente com o **jar real do app** (`socket.io-client:2.1.0`) contra o Hub |
| `RestTest` | 21 | REST nao pode virar um segundo banco: toda escrita passa pelo Store e e anunciada no socket; `/api` e `/api/v1` veem o mesmo Hub |
| `DialetoTest` | 5 | fixtures JSON geradas pelo `hub_store.py` real sao lidas pelos parsers do app (e o JSON do Hub tambem) |
| IA, memoria, relatorio | 17 | tool-calls, recuperacao de contexto e geracao do relatorio |

O `DialetoTest` usa fixtures em `core/src/test/resources/dialeto/` geradas pelo
script `tests/gerar_fixtures_dialeto.py` do repo `pentestlink-servidor`. Elas
nao sao JSON escrito a mao: sao a saida real do `hub_store.py`. Se o dialeto
mudar de proposito, regere as fixtures e rode o teste de novo.

O CI (`.github/workflows/ci.yml`) roda `./gradlew :core:test` em cada push e
pull request.

## Instalar

Instalar direto:

```bash
adb -s e60ee42c install -r -g app/build/outputs/apk/debug/app-debug.apk
```

Se a MIUI voltar a barrar (`INSTALL_FAILED_USER_RESTRICTED`), o caminho e
`adb push` para `/sdcard/Download/` e tocar no arquivo no proprio celular.

Depois de instalar: abrir o app e tocar **INICIAR HUB**. O servico e
foreground, entao o Android nao mata; `BootReceiver` relanca depois de
reiniciar (se o autostart estiver ligado em AJUSTES).

## Icone

O launcher desenha a mascara (circulo/quadrado arredondado) -- o app ja aparece
arredondado sem nenhum formato nosso. As camadas sao geradas da arte:

```bash
python3 tools/gerar_icones.py "$HOME/Downloads/Servidor Neon em Espiral Energética.png"
```

O script mede a cor das bordas da arte (`#000009`) e usa como `background`, e
reduz a spiral para os 72dp centrais (a safe zone) no `foreground`, para o
mascote do launcher nao cortar nada.

Medido: o conteudo brilhante tem raio maximo de 33,6dp contra os 36dp da
mascara circular -- **0% do conteudo cai fora**.

## Como usar

1. Instalar e abrir o app. Com autostart ligado, o hub inicia sozinho; o painel
   mostra os IPs (Wi-Fi e Tailscale), a porta e o **token**.
2. O parceiro conecta em `http://<ip>:5000` com
   `auth = { "token": "<token>" }`. No REST, use somente
   `Authorization: Bearer <token>`; nunca coloque o segredo na URL.

Do Arch, com o Tailscale do celular ligado:

```bash
curl http://100.79.55.68:5000/healthz
curl -H "Authorization: Bearer $TOKEN" http://100.79.55.68:5000/api/v1/chat
curl -H "Authorization: Bearer $TOKEN" -o backup.json http://100.79.55.68:5000/api/v1/backup
```

## REST

`/api/v1` e a rota canonica. `/api` continua funcionando como **alias** e serve
exatamente as mesmas rotas, porque o overlay e scripts antigos nao podem parar
de funcionar de um dia para o outro. As duas entram no mesmo `Hub`: escrever
pela v1 aparece na hora em `/api` e no socket (e vice-versa).

| Metodo | Rota | O que faz |
|---|---|---|
| GET | `/healthz` | vivo, sem token |
| GET | `/api/v1/chat` | lista as mensagens |
| POST | `/api/v1/chat` | envia (`{"texto": ...}`) e anuncia `chat_nova` |
| DELETE | `/api/v1/chat/{id}` | apaga e anuncia `chat_apagada` |
| GET | `/api/v1/tasks` | lista as tasks |
| POST | `/api/v1/tasks` | cria (`{"titulo": ...}` ou `{"texto": ...}`) e anuncia `task_nova` |
| PATCH | `/api/v1/tasks/{id}` | alterna `feito` (ou forca com `{"feito": false}`) |
| DELETE | `/api/v1/tasks/{id}` | apaga e anuncia `task_apagada` |
| GET | `/api/v1/relatorios` | lista relatorios |
| GET | `/api/v1/info` | info do aparelho + contagens |
| GET | `/api/v1/backup` | tudo em um JSON (`spook-backup/1`) |

O REST nao e um caminho paralelo: usa o mesmo `Store` e o mesmo `Hub.broadcast`,
entao quem esta no socket ve na hora o que veio pelo `curl` (e vice versa).
Toda rota de `/api` tambem responde em `/api/v1`; nao existe uma segunda copia
do codigo para manter sincronizada.

## Backup sem Drive

O botao **GERAR BACKUP** em AJUSTES grava
`getExternalFilesDir("backup")`, que o `adb pull` pega sem root:

```bash
adb -s e60ee42c pull /sdcard/Android/data/com.taylor.spook.server/files/backup/ .
```

## Dialeto

O app `PentestLink` e o servidor Python nao falam exatamente igual, entao o Hub
aceita os dois e **manda os dois campos**:

| Conceito | App (`PentestLink`) | Python (`servidor.py`) | O Hub aceita/manda |
|---|---|---|---|
| criar task | `task_nova` `{titulo, due_date}` | `task_nova` `{titulo, due_date}` | `task_nova` e o antigo `task_criar`; `titulo` **e** `texto` |
| marcar | `task_atualizada` `{id, feito}` | `task_atualizada` `{id, feito}` | idem (faz upsert se nao existir) |
| vencimento | `task_due_date` `{id, due_date}` | `task_due_date` `{id, due_date}` | idem; `due_date: 0` remove o campo |
| autor | `criado_por` | `criado_por` | no topo **e** em `extra` |
| apagar | `task_apagada` | `task_apagada` | `task_apagada` e o antigo `task_apagar` |
| hora | `ts` em **ms** | `ts` em **ms** | `ts` ms **e** `iso` ISO-8601 UTC |

`iso` sai como texto, nunca como numero: `put(Double)` escreveria `1.79E9` e
quebraria `Instant.parse`/`OffsetDateTime.parse` de quem lê.

`due_date` e `ts` sao sempre **milissegundos** (13 digitos). O app passa esse
valor direto para o calendario/lembrete; segundos apareceriam em 1970.

Do lado Python, `cd pentestlink-servidor && .venv/bin/python -m pytest -q tests`
verifica o mesmo contrato a partir da saida real do `hub_store.py`. O CI roda
esses testes e compila todos os modulos (`.github/workflows/ci.yml`).

## Estado

Funciona e testado no `redmi-note-11` (Android 13): foreground service, boot,
banco local com o schema do :core, Engine.IO v4 em `0.0.0.0:5000`, as quatro
abas (PAINEL/CHAT/TASKS/AJUSTES), REST completo e backup.

Verificado ponta a ponta do Arch pelo Tailscale: socket.io (mesmo jar do app)
conectando, `chat_listar`/`task_listar`, `chat_nova` e `task_atualizada`
recebidos quando a acao sai da UI do celular, REST nos dois sentidos e
`/api/backup`.

Falta: painel Web, IA, scans/comandos Android e envio de relatorio (o
`relatorios` hoje so lista).
