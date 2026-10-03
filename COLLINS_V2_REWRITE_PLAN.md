# Collins v2 — план полного переписывания

> Редакция от 3 октября 2026. Заменяет предыдущую версию плана целиком.
>
> Что изменилось: план пересобран после разбора Dream Displays `1.10.0-preview.3` (commit `42af16c3`, папка `dreamdisplays/`) и текущего кода Collins `1.4`. Раздел про кинотеку, TMDB, Jellyfin, PeerTube и LightStream удалён полностью: Collins остаётся плеером экранов, каталогов фильмов в нём нет. Добавлен отдельный слой «доступ из РФ» (сеть, прокси, relay) — это главная фишка, которой у Dream Displays нет.

### Принятые решения

| Решение | Почему |
|---|---|
| Поддержка **всех** версий Minecraft от 1.21 до 26.4 включительно, Fabric и NeoForge | «супер совместимость» — шире, чем у Dream Displays (у них 5 версий) |
| Velocity и BungeeCord — в первом релизе | та же цель: работать в любой серверной конфигурации |
| Манифест инструментов и зеркало — на собственном хосте владельца проекта (Германия, домен `.org`) | не зависеть от GitHub при раздаче yt-dlp и обновлений |
| Публичного relay от проекта нет: relay держит админ каждого Minecraft-сервера для своих игроков | трафик растёт с числом зрителей конкретного сервера, а не всех пользователей мода; см. 8.4.1 |
| Хост проекта поднимает relay только для бенчмарков, закрытый allowlist’ом | нужен для замеров Этапа 6, не для игроков |
| Центральный relay проекта для всех пользователей мода, оплачиваемый доходом с Modrinth, — отклонён на 1.0 | расходы растут с часами просмотра всей аудитории, а доход Modrinth от этого не растёт; владелец проекта становится оператором ретрансляции чужого контента для всех; одна точка отказа и цель для атак. Multi-tenant relay (8.4.0) оставляет возможность вернуться к идее позже |
| Forge — третий загрузчик рядом с Fabric и NeoForge | запрос владельца проекта: максимальная совместимость |
| Relay выходит отдельным обновлением после 1.0 | ядро и стабильность важнее; см. 8.6 |
| Личные экраны и чат-приглашения работают без серверной части | можно смотреть самому и звать друзей на любом сервере; см. 15A |
| Relay — необязательный слой: ядро, стабильность и оптимизация от него не зависят, релиз им не блокируется | relay решает только одну задачу (YouTube/Twitch у игроков из РФ без VPN); см. 8.6 |
| Хост проекта: 1 vCPU, 2 GB RAM, 25 GB NVMe, канал 100 Мбит/с | хватает с запасом: манифест — килобайты, зеркало yt-dlp — сотни мегабайт, бенчмарк relay на 10 зрителей 720p — ~25 Мбит/с |
| JVM-часть пишется на **Java 21**, Kotlin не используется | см. раздел 7.2 |
| Маппинги — официальные Mojang (+ Parchment на 1.21.x) для всех версий | 26.x не обфусцирован и Yarn для него не выпускается; одни имена во всём коде |

## 1. Коротко

Collins v2 — это:

- **одно Rust-ядро** (`collins-media`) на libav, которое в одном процессе и одной сессии читает сеть, демуксит, декодирует видео **и аудио**, держит A/V sync и отдаёт I420/NV12 кадры и PCM;
- **никаких скачиваний видео на диск**, никаких FFmpeg-subprocess в обычном playback, никаких JavaCV/JavaCPP;
- **никаких загрузок с GitHub при первом запуске**: урезанный FFmpeg статически вшит в нашу native-библиотеку и лежит прямо в jar на Modrinth;
- **сетевой слой, рассчитанный на РФ**: свой HTTP/TLS в Rust, прокси для всего трафика (включая сам видеопоток), DoH, проверка доступности, и **Collins Relay** — сервер один раз тянет поток и раздаёт его всем зрителям экрана;
- **звук через OpenAL самого Minecraft**: позиционный, с EFX-окклюзией и реверберацией, без отдельного javax.sound-тракта;
- серверная авторитетность, delta-протокол, UI по `Shift + ПКМ`;
- **каждая версия Minecraft от 1.21 до 26.4** на Fabric и NeoForge, Paper/Purpur/Folia, Velocity и BungeeCord — из одной кодовой базы и одной CI-матрицы.

Цель — не «ещё один видеомод», а самый быстрый и лёгкий из существующих, и единственный, который нормально работает у игроков из России без VPN.

## 2. Аудит Collins v1

Текущее состояние (`master`, mod `1.4`, Fabric 1.21.8 + ветки `1.21.11`, `26.1`):

- `VideoPlayer.java` — 1586 строк, `YouTubeResolver.java` — 1504, `VideoCache.java` — 1044: монолиты, смешаны resolve, загрузка, кэш, decode и lifecycle;
- основной путь для VOD — скачать ролик (yt-dlp + ffmpeg), положить в disk cache до 16 GiB и только потом играть; streaming — экспериментальная надстройка с fallback обратно на полное скачивание;
- JavaCV + JavaCPP + FFmpeg GPL natives: Fabric jar около 33,5 MiB, из них почти всё — bytedeco;
- пул из 60 кадров `int[]` на экран: до ~475 MiB heap на один 1080p экран;
- hardware decode и YUV-на-GPU выключены по умолчанию;
- на экран — свой decoder thread с `MAX_PRIORITY`, свой audio line, иногда несколько внешних процессов; глобального бюджета нет;
- остановка одного экрана может убить процессы других (глобальная отмена);
- в рабочем дереве незакоммиченный эксперимент: `RemuxStreamPipe` (внешний FFmpeg remux в Matroska pipe, потом второй FFmpeg внутри JavaCV читает его) и `GpuTextureUploader`;
- сервер раз в секунду рассылает полный snapshot экранов, YAML пишется синхронно после каждой команды;
- Paper-плагин сам качает yt-dlp/ffprobe ради длительности ролика (`FFprobeUtil`, `ToolsDownloader`);
- `folia-supported: true` стоит без реальной scheduler-модели;
- UI нет — только команды и Cloth Config через ModMenu.

Что в v1 ценно и переносится как знание (не как код):

- **VK Video и RuTube** уже поддерживаются — у Dream Displays их нет вообще;
- `SecureTlsClient`: опыт обхода DNS-подмены (DoH на захардкоженные IP Cloudflare/Google/Quad9) и DPI-триггеров на TLS-отпечаток Java (HTTP/1.1 + TLS 1.2 + узкий набор шифров) — прямо то, что нужно для РФ;
- `TwitchHlsProxy`: фильтрация stitched-рекламы в Twitch HLS;
- server-authoritative timeline, playlists, session ID против кадров старой сессии;
- направление «YUV-плоскости + шейдер + PBO».

## 3. Разбор Dream Displays

Изучено: `native/` (Rust, ~6,3k строк), `media/*` (~17,9k строк Kotlin), `platform/client` (~19,6k), `platform/server` (~14k), `core`, `api`, CI, CHANGELOG, Modrinth. Всего ~600 Kotlin-файлов, 1475 коммитов, лицензия LGPL-3.0, ~84 тыс. загрузок на Modrinth.

### 3.1 Как у них устроено

- **Видео**: Rust-крейт `dreamdisplays-lav` поверх `ffmpeg-next`, вызывается из Kotlin через Java FFM (Panama). libav открывает URL сам (`avformat` http/tls), декодирует только **видео**, через `swscale` вписывает кадр в целевой размер с чёрными полями на CPU и отдаёт I420 (`dd_lav_read_frame_i420_pts`). HW decode: D3D11VA/DXVA2, VAAPI, VideoToolbox, CUDA с fallback на software.
- **Аудио**: отдельный **FFmpeg CLI subprocess** на каждый экран, PCM через pipe в `javax.sound.sampled.SourceDataLine` (`AudioSink.kt`). То есть на экран — два независимых декодера одного источника и два сетевых соединения; в `MediaPlayer.kt` прямо есть guard от рассинхрона EOS между ними.
- **3D-звук**: собственная DSP-цепочка на JVM (`media/audio`: binaural, reverb, stereo panner) плюс `VoxelAcousticsProbe` — raytrace блоков вокруг экрана для окклюзии и реверберации.
- **Мгновенный возврат к экрану**: `PacketRing` в Rust хранит последние N секунд **закодированных** пакетов от keyframe; при уходе экрана сохраняется snapshot, при возврате `dd_lav_open_replay` декодирует из памяти без сети. Бюджет warm/replay считается от RAM/VRAM (`WarmParkPolicy.kt`).
- **Chunked ranges для googlevideo**: YouTube отдаёт `gir=yes` форматы со скоростью битрейта на одном длинном GET, поэтому seek медленный. Они режут чтение на запросы по 8 MiB (`native/lav/src/chunked.rs`) с собственным pacing — seek становится быстрым.
- **Resolver’ы**: in-process API-клиенты для Twitch, Kick, Vimeo, Bilibili; YouTube — NewPipeExtractor + гонка нескольких yt-dlp клиентов + InnerTube для поиска; resolver’ы стартуют с задержкой 400 мс друг за другом и первый успешный побеждает.
- **Рендер**: Y/U/V текстуры, persistently-mapped PBO ring с fence (GL 4.4) или unsynchronized map (macOS GL 4.1); Stonecutter-гейты по версиям; изогнутые экраны по ступенькам/плитам (`ConformingMesh`).
- **Протокол**: kotlinx-serialization protobuf, append-only `PacketType` с явными id, `ClientHello` с capabilities, режимы `LOCAL / SYNCED / BROADCAST` + эфемерная watch party с ready-check, `Timeline(positionMs, serverTimeMs, paused, durationMs, loop)`.
- **Платформы**: Fabric, Quilt, NeoForge, Paper/Folia/Purpur, Velocity, BungeeCord; Minecraft 1.21.1, 1.21.11, 26.1.2, 26.2, 26.3 (experimental) из одной Stonecutter-матрицы `versions.json`.
- **Фичи**: PiP, fullscreen, отдельное popout-окно, субтитры (WebVTT), главы, выбор аудиодорожки по языку, поиск YouTube, шорткаты в меню, WorldGuard-уровни доступа, расписание, репорты, LuckPerms.

### 3.2 Где у них слабые места (проверено по коду)

| Проблема | Где видно | Последствие |
|---|---|---|
| Аудио — отдельный FFmpeg subprocess на экран | `AudioSink.kt`, `MediaProcess.kt`, комментарий в `MediaPlayer.kt` | 2 декодера и 2 соединения на экран, лишний процесс, сложная склейка A/V, guard’ы от дрейфа |
| FFmpeg shared libs качаются при первом запуске из `BtbN/FFmpeg-Builds` **releases/latest** | `LavFfmpeg.kt` | версия runtime не совпадает с той, под которую собран CI (`BTBN_FFMPEG_TAG`), нет SHA-256, нужен доступ к GitHub |
| FFmpeg CLI тоже качается с `download/latest` (GPL master build) | `FFmpegBinary.kt` | ещё одна загрузка десятков MiB без проверки хеша |
| yt-dlp качается с GitHub и **сам обновляется** раз в неделю | `YtDlpBinary.kt` (`maybeSelfUpdate`) | непроверяемый исполняемый код, поведение меняется без релиза |
| Прокси есть только для resolver’а (yt-dlp/NewPipe), сам видеопоток через libav идёт напрямую | `ResolverConfig.ytdlpProxy`, `lav/src/session.rs` | в РФ ссылка резолвится, а googlevideo всё равно троттлится |
| Нет ничего про VK Video / RuTube | `media/source/*` | для русскоязычной аудитории половина контента недоступна |
| SSRF-проверка в JVM, а соединение открывает libav со своим DNS и своими redirect’ами | `MediaHostGuard.kt` vs `dd_lav_open` | окно DNS-rebinding и непроверенные redirect’ы внутри native |
| Кадр масштабируется и паддится на CPU (`swscale` + `fill_bars`) | `lav/src/session.rs`, `scale.rs` | лишний CPU на каждом кадре, хотя GPU сделал бы это бесплатно |
| Одинаковый URL на нескольких экранах декодируется отдельно | общий decode не найден | 3 экрана с одним роликом = 3× сеть, CPU, RAM |
| Синхронизация без оценки RTT | `TimelineFollower.kt` проецирует от момента получения пакета | постоянная ошибка примерно на половину пинга |
| Тяжёлый клиент: Kotlin stdlib, kotlinx, OkHttp, Caffeine, NewPipe, а в общий Fabric jar ещё и серверные SQLite/Exposed/Hikari | `platform/client/fabric/build.gradle.kts` | NeoForge jar 25,1 MiB **плюс** runtime-загрузки; Paper jar 15,5 MiB |
| Масштаб: ~600 файлов, классы на 800–1250 строк | `MediaPlayer.kt`, `PlaybackSessionManager.kt`, `DisplayScreen.kt` | дорого поддерживать, много флагов `-Ddreamdisplays.*` вместо одной модели |

### 3.3 Что берём как идеи

Packet-ring replay для мгновенного возврата; chunked ranges для googlevideo; адаптивный бюджет warm/park от RAM/VRAM; I420 → три текстуры → шейдер; persistently-mapped PBO с fence; append-only protocol id и capabilities в hello; режимы LOCAL/SYNCED/BROADCAST и watch party с ready-check; raytrace акустики; изогнутые экраны; in-process API-resolver’ы вместо yt-dlp там, где у платформы есть простой API; гонка resolver’ов со сдвигом старта; Stonecutter-матрица в `versions.json`; ABI version + `catch_unwind` на каждой C-границе; interrupt callback для мгновенной отмены сетевого чтения; логи без query-string подписанных URL.

### 3.4 Лицензия

Dream Displays — LGPL-3.0, Collins — GPL-3.0. LGPL-3.0 код юридически можно включать в GPL-3.0 проект с сохранением копирайтов. Но Collins пишется своим кодом: так проще держать маленький размер и свою архитектуру. Если какой-то кусок всё же переносится (например, алгоритм chunked pacing), в файле сохраняется исходный копирайт, а в `NOTICE` — ссылка на источник.

## 4. Чем Collins v2 будет лучше

Каждый пункт измеряемый и проверяется в критериях готовности (раздел 21).

1. **Одна сессия на A/V.** Один demux, одно соединение, видео и аудио декодируются в одном native-потоке, audio clock — master прямо в ядре. Ни одного subprocess при воспроизведении.
2. **Ноль runtime-загрузок для playback.** Урезанный FFmpeg (только нужные декодеры и демуксеры) статически вшит в `collins_media` для каждой платформы и лежит в jar. Работает офлайн, из РФ, за корпоративным фаерволом. Jar скачивается с CDN Modrinth, который доступен в РФ.
3. **Доступ из РФ как функция, а не совет «включите VPN».** Свой сетевой стек в Rust: прокси для всего трафика, DoH, TLS-профиль без DPI-триггеров, автоматическая проверка доступности хоста и Collins Relay (раздел 8).
4. **Collins Relay с fan-out.** В режиме SYNCED двадцать игроков смотрят один ролик — сервер скачивает его один раз и раздаёт из кэша. Для РФ это ещё и обход троттлинга: игрок качает не с googlevideo, а с Minecraft-сервера.
5. **Один decoder на одинаковый контент.** Одинаковый URL + общий timeline = одна сессия и одна текстура на все экраны.
6. **Звук через OpenAL Minecraft.** Позиционирование, громкость категорий, устройство вывода и HRTF берутся из движка игры; окклюзия и реверберация — через EFX-фильтры OpenAL Soft, без DSP на JVM.
7. **Масштаб на GPU.** Декодер отдаёт кадр в нативном размере (или в размере выбранной дорожки), letterbox и fit/fill делает шейдер. Resolver выбирает качество по реальному размеру экрана на мониторе игрока.
8. **Точный sync.** PING/PONG оценка смещения часов и RTT, а не проекция от момента получения пакета.
9. **VK Video и RuTube первого класса** (плюс Яндекс Диск и Облако Mail.ru как share-links), поиск по YouTube + VK Video + RuTube в одном окне.
10. **Лёгкий jar.** Клиент на Java 21 без Kotlin stdlib, OkHttp, Caffeine, SQLite. Java-часть ≤ 3 MiB, universal jar с natives ориентировочно ≤ 16 MiB (точная цифра — после Этапа 2).

## 5. Цели и не-цели

Цели:

1. Потоковое воспроизведение HTTP(S) файлов, HLS и YouTube adaptive-форматов без сохранения ролика на диск.
2. Первый кадр быстро, возврат к экрану мгновенно, seek меньше секунды.
3. Предсказуемые RAM/CPU/GPU с жёсткими лимитами.
4. Работа у игроков из РФ без VPN хотя бы через Relay.
5. UI экрана по `Shift + ПКМ` и админ-меню по дизайну из `DESIGN.md` (The Projection Booth).
6. Fabric + NeoForge клиент, Paper + Folia сервер, Fabric/NeoForge dedicated server — из одной кодовой базы и одной CI-матрицы.

Не-цели:

- каталоги фильмов, кинотеки, интеграции с TMDB/Jellyfin/Plex и любыми «онлайн-кинотеатрами»;
- обход DRM (Widevine/FairPlay/PlayReady), передача cookies платных подписок;
- серверный транскодинг (дорого по CPU; Relay только пересылает байты);
- встроенный браузер/Chromium/MCEF;
- открытый HTTP-прокси для чего угодно (Relay отдаёт только то, что сервер сам разрешил).

## 6. Целевые метрики

Измеряются в контролируемом бенчмарке (раздел 20), сравниваются с v1 и Dream Displays на одной машине.

| Метрика | Цель |
|---|---|
| Первый кадр, direct MP4/HLS | ≤ 1,0 с |
| Первый кадр, YouTube cold, напрямую | ≤ 2,5 с |
| Первый кадр, YouTube через Relay | ≤ 3,5 с |
| Возврат к экрану из replay-кэша | ≤ 150 мс до движущегося кадра |
| Seek в VOD | ≤ 0,8 с |
| A/V рассинхрон | ≤ 40 мс |
| Отклонение от серверного timeline | ≤ 80 мс при пинге до 150 мс |
| Память активной 1080p сессии (heap + native) | ≤ 64 MiB |
| Java heap на сессию | ≤ 8 MiB (кадры живут в native/direct memory) |
| Очередь кадров | ≤ 4 кадров или ≤ 150 мс |
| Потоки на активную сессию | ≤ 2 (I/O+demux, decode) + общие пулы |
| Subprocess при playback | 0 |
| Скачивания при первом запуске клиента | 0 |
| Java-часть jar | ≤ 3 MiB |
| Universal jar с natives | ≤ 16 MiB (уточнить после Этапа 2) |
| Upstream-трафик Relay на N зрителей SYNCED-экрана | ≈ 1× битрейт, не N× |

## 7. Архитектура

```text
Server (Paper/Folia или dedicated Fabric/NeoForge)
  domain + use cases + permissions + timeline
  delta protocol ──────────────────────────────┐
  Collins Relay (опционально, отдельный порт)   │
        ▲ fan-out кэш чанков                    │
        │                                      ▼
Client                                 PlaybackCoordinator
  ResolverChain ──► MediaDescriptor ──► MediaSession (JNI)
                                         │
                         collins_media (Rust)
                           NetLayer (rustls, proxy, DoH, relay)
                           libav demux (custom AVIO)
                           video decode (sw/hw) ──► I420/NV12 ring
                           audio decode + swresample ──► PCM ring
                           A/V clock, packet ring (replay)
                                         │
                     ┌───────────────────┴──────────────┐
                 GPU upload (PBO)                   OpenAL stream source
                 YUV shader → экран/превью/PiP      позиция, EFX
```

### 7.1 Gradle-модули

```text
collins-protocol/        пакеты, codecs, wire id, лимиты, версии (чистая Java, без MC)
collins-domain/          Screen, Playlist, PlaybackState, Timeline, Permission
collins-server-core/     use cases, delta events, repository ports, relay tickets
collins-server-paper/    Paper/Folia entrypoint, SchedulerPort, команды, messaging
collins-server-mod/      dedicated server на Fabric/NeoForge (входит в тот же jar, что и клиент; Этап 9)
collins-relay/           HTTP relay: кэш чанков, тикеты, лимиты (встраивается в сервер или запускается отдельно)
collins-proxy-core/      общая сеть экранов между серверами, маршрутизация пакетов
collins-proxy-velocity/  адаптер Velocity
collins-proxy-bungee/    адаптер BungeeCord
collins-client-core/     coordinator, state machine, clocks, resolver chain, JNI-обёртка (без классов Minecraft)
collins-client-ui/       модели экранов и виджетов, тема Projection Booth (без классов Minecraft)
collins-client-mc/       весь код, касающийся Minecraft: рендер, звук, raycast, отрисовка UI (Stonecutter)
collins-client-fabric/   entrypoints Fabric
collins-client-neoforge/ entrypoints NeoForge
native/collins-media/    Rust: net, demux, decode, sync, replay
native/ffmpeg-build/     скрипты сборки урезанного статического FFmpeg
```

Модулей много, но в итоговый jar попадает только нужное; количество модулей не увеличивает размер.

### 7.2 Язык: Java 21

Решено: Java. Kotlin здесь не даёт выигрыша, который окупил бы цену:

- Kotlin stdlib — около 2 MiB в каждом jar (или обязательная зависимость `fabric-language-kotlin` / `kotlinforforge`, разная на каждом загрузчике), а цель Java-части — ≤ 3 MiB;
- самая горячая часть (сеть, decode, sync) всё равно в Rust; на JVM остаётся состояние, протокол, UI и glue к Minecraft, где Java 21 хватает: `record`, `sealed interface`, `switch` с pattern matching, virtual threads для блокирующих resolver’ов;
- корутины не нужны: отмена и таймауты живут в native-сессии, а resolver’ы — ограниченный пул задач с `CompletableFuture`;
- Stonecutter, Loom и ModDevGradle с Java проще; на 1.21.x и 26.x одинаковые исходники, общий уровень языка — Java 21 даже там, где игра работает на Java 25.

Вернуться к вопросу можно только если появится конкретная задача, где Kotlin экономит заметный объём кода. Смешивать два языка в одном модуле нельзя.

## 8. Сеть и доступ из РФ

Это главный отличительный слой. Все HTTP(S) запросы клиента — и resolver’ов, и самого видеопотока — идут через один сетевой стек с одной политикой.

### 8.1 Где живёт сеть

Сеть реализуется в Rust внутри `collins_media`, а не через `http/tls` протоколы libav:

- libav получает данные через **custom AVIO** (`avio_alloc_context`), а сегменты HLS открывает через переопределённый `AVFormatContext.io_open` — значит каждый байт, включая HLS-сегменты, идёт через наш стек;
- FFmpeg собирается **без сетевых протоколов** — у libav физически нет пути «в обход» нашей политики;
- TLS — `rustls` (без OpenSSL, одинаково на всех ОС), HTTP/1.1 с keep-alive, range-запросы;
- Java-resolver’ы ходят в сеть через тот же стек по JNI (`collins_http_request`) — один пул соединений, один DNS-кэш, одни настройки прокси. Fallback на `java.net.http` допустим только до загрузки native.

### 8.2 Сетевые профили

Профиль выбирается автоматически и может быть зафиксирован в настройках:

| Профиль | Что делает |
|---|---|
| `direct` | обычное соединение, системный DNS |
| `resilient` | DoH (Cloudflare/Google/Quad9 по IP, как в v1 `SecureTlsClient`), HTTP/1.1, TLS-профиль без лишних расширений, увеличенные таймауты |
| `proxy` | HTTP CONNECT или SOCKS5 для всего трафика или только для выбранных хостов (`youtube`, `googlevideo`, `twitch` и т.д.) |
| `relay` | медиа-трафик для выбранных платформ идёт через Collins Relay сервера |

Опционально и выключено по умолчанию: фрагментация TLS ClientHello (известный способ пройти SNI-DPI). Помечается как экспериментальная функция, потому что это игра в догонялки с провайдерами; надёжный путь — Relay.

### 8.3 Проба доступности

При первом обращении к платформе за сессию (и затем раз в N минут) клиент делает дешёвую пробу:

1. DNS через системный резолвер и через DoH — сравнить ответы (подмена DNS видна сразу);
2. TLS handshake к медиа-хосту;
3. range-запрос 256 KiB и замер скорости.

Если скорость ниже `битрейт выбранной дорожки × 1,5` или соединение рвётся — для этой платформы включается следующий профиль по цепочке `direct → resilient → proxy (если настроен) → relay (если сервер предлагает)`. Результат пробы кэшируется на сессию игры и показывается в диагностике экрана («YouTube: троттлинг, идём через Relay»).

### 8.4 Collins Relay

Relay — HTTP(S)-сервер, который сервер Minecraft (или отдельная машина) держит для своих игроков.

Как работает:

1. Админ включает relay в `config.yml`, задаёт порт/публичный адрес и список платформ (`youtube`, `twitch`, `*`).
2. Сервер сообщает в `WELCOME`, что relay есть, и для каких платформ.
3. Когда клиенту нужен relay, он просит у сервера **тикет** на конкретный экран. Сервер сам резолвит медиа (на сервере, через свой resolver chain — его IP и подписанные ссылки совпадают), выпускает HMAC-тикет на `(playerId, screenId, mediaKey, expiresAt)` и отдаёт клиенту relay-URL.
4. Relay принимает только запросы с валидным тикетом и только к медиа, которое сервер сам разрешил. Произвольный URL через relay не открыть — это не открытый прокси.
5. Upstream читается чанками по 4–8 MiB (как chunked ranges у DD), чанки кладутся в общий кэш `(mediaKey, track, chunkIndex)` — RAM LRU + опциональный дисковый LRU с жёстким лимитом. Одновременные запросы одного чанка схлопываются (singleflight).
6. Для SYNCED/BROADCAST экранов relay делает read-ahead по timeline: зрители почти всегда попадают в кэш, upstream ≈ 1× битрейт.
7. Подписанные ссылки googlevideo протухают — relay сам обновляет их через серверный resolver, клиент этого не замечает.

Ограничения и честность:

- relay тратит исходящий трафик сервера; в админ-меню виден текущий битрейт, число зрителей, hit-rate кэша и прогноз трафика;
- лимиты: максимум зрителей, максимум одновременных медиа, cap качества (например, 720p для relay), rate limit на игрока;
- многие хостинги дают только один порт — поэтому relay можно запустить **отдельно** (`collins-relay.jar` или Docker на любом VPS), сервер выдаёт тикеты, relay проверяет их общим секретом;
- туннель видео через соединение Minecraft (plugin messages) отклонён: 2–5 Мбит/с на игрока в том же TCP, что и игровые пакеты, ухудшает пинг и нагружает netty-потоки сервера.

### 8.4.0 Развёртывание relay

- relay работает за обычным reverse proxy (nginx, Caddy): TLS может завершаться на прокси, relay доверяет `X-Forwarded-For` только от адресов из `trusted-proxies`;
- клиенты видят только адрес relay (домен), а не IP Minecraft-сервера, если relay стоит на отдельной машине;
- **multi-tenant**: один relay может обслуживать несколько Minecraft-серверов, у каждого свой ключ подписи тикетов и свои квоты (зрители, Мбит/с, трафик в месяц). Это позволяет сети серверов держать один общий relay, а если когда-нибудь появится общий relay сообщества, ничего не придётся переписывать;
- документация `docs/relay.md`: запуск в Docker (`docker compose`), через systemd, примеры конфигов nginx и Caddy, расчёт трафика, настройка лимитов, диагностика;
- CDN вроде Cloudflare перед relay не рекомендуется: условия бесплатных тарифов ограничивают раздачу видео, а доступность таких CDN из РФ сама по себе нестабильна.

### 8.4.1 Сколько стоит relay

Кто платит: relay запускает админ конкретного Minecraft-сервера для своих игроков. У проекта Collins общего публичного relay нет и не планируется. Это был бы открытый сервис, трафик которого растёт вместе со всей аудиторией мода.

Fan-out экономит **входящий** трафик relay: один ролик скачивается с upstream один раз. **Исходящий** всё равно равен «зрители × битрейт»: каждому игроку свои байты.

Ориентиры (битрейт YouTube H.264 примерно 1,5–2,5 Мбит/с для 720p и 3–5 Мбит/с для 1080p; уточнить замером на Этапе 0):

| Сценарий | Исходящий поток | Трафик за час |
|---|---|---|
| 10 зрителей, 720p | ~25 Мбит/с | ~11 ГБ |
| 50 зрителей, 720p | ~125 Мбит/с | ~56 ГБ |
| 50 зрителей, 1080p | ~250 Мбит/с | ~110 ГБ |
| 200 зрителей, 720p | ~500 Мбит/с | ~225 ГБ |

- CPU почти не нужен: relay копирует байты, без транскодинга. Хватит 2 vCPU.
- RAM — под кэш чанков, 512 MiB – 2 GiB по конфигу.
- Узкие места — канал (порт 1 Гбит/с ≈ 200 зрителей 1080p или 400 зрителей 720p) и месячный лимит трафика тарифа.
- Главный рычаг экономии — cap качества для relay (по умолчанию 720p). Через relay идут только игроки, у которых прямой доступ не работает, остальные качают напрямую.

В админ-меню relay показывает текущий исходящий поток, трафик за сутки и месяц и прогноз до конца месяца. Есть жёсткие лимиты: максимум зрителей, максимум Мбит/с, месячный лимит, после которого relay сам выключается и игроки получают понятную ошибку.

### 8.5 Платформы, доступные в РФ напрямую

VK Video и RuTube — first-class resolver’ы с тестами (Этап 5), не «бонус». Яндекс Диск и Облако Mail.ru поддерживаются как share-ссылки на файлы (как Google Drive/Dropbox у DD). Поиск в UI объединяет YouTube, VK Video и RuTube, источники помечены.

### 8.6 Collins без relay

Relay не входит в ядро. Всё, что делает Collins быстрым и стабильным, работает без него: Rust-ядро, одна сессия на A/V, потоковое воспроизведение без диска, отсутствие загрузок, coordinator с бюджетами, общий decoder на одинаковые экраны, packet-ring replay, GPU-рендер, OpenAL-звук.

Что получает игрок из РФ на сервере **без** relay:

| Источник | Без relay |
|---|---|
| VK Video, RuTube, Яндекс Диск, Облако Mail.ru | работает напрямую |
| Прямые ссылки на файлы и HLS на доступных хостах | работает напрямую |
| YouTube, Twitch | работает, если у игрока свой VPN или прокси (профиль `proxy` — прокси задаётся один раз в настройках Collins и применяется только к нужным хостам, остальная игра идёт напрямую), либо если сработает экспериментальный профиль `resilient` |
| YouTube, Twitch без VPN и без relay | честная ошибка с подсказкой: «включите прокси в настройках Collins или попросите админа включить relay» |

Рассмотренные альтернативы relay, которые в план **не** входят:

- публичные зеркала YouTube (Invidious/Piped) — чужие серверы, часто падают, сами бывают заблокированы; их нельзя сделать базой стабильной системы;
- P2P между игроками (игрок вне РФ раздаёт остальным) — NAT, нестабильные домашние каналы и сложная безопасность ради редкого случая.

Порядок работы: сначала стабильное ядро без relay (Этапы 2–5, 7–8), relay — отдельной частью Этапа 6, которую при нехватке времени можно выпустить после 1.0.

## 9. Native core `collins-media`

### 9.1 Граница Java ↔ Rust

- **JNI**, не FFM: работает одинаково на Java 21 (MC 1.21.x) и Java 25 (MC 26.x); FFM в Java 21 ещё preview API;
- узкий ABI с версией (`collins_abi_version()`), Java проверяет её при загрузке и отказывается работать с чужой версией;
- каждая точка входа завёрнута в `catch_unwind`, паника логируется и превращается в код ошибки;
- хэндлы — непрозрачные `long`; повторное закрытие и устаревший хэндл безопасны;
- данные кадров отдаются в **direct ByteBuffer, выделенный один раз на сессию** (без копий в heap);
- ошибки — типизированные коды + `collins_session_error(handle)` с текстом без query-string.

Минимальный API:

```text
open(descriptor_json, options) -> session
  descriptor: video/audio tracks, headers, seek support, live, expiresAt
  options: target max size, hw policy, start position, net profile, cache window
poll_video(session, dst_planes) -> {ok, pts, w, h, format} | again | eof | error
poll_audio(session, dst_pcm)    -> {ok, pts, frames} | again | eof | error
clock(session) -> audio_pts_ns, buffered_ms, state
seek(session, pts_ns)
set_track(session, video_track, audio_track)   // смена качества/языка
set_paused(session, bool)
stats(session) -> bitrate, buffer, dropped, decoder, hw backend, net profile
snapshot(session) -> replay blob (packet ring)
open_replay(blob, options) -> session
kill(session)   // мгновенно прервать сеть/decode из любого потока
close(session)
http_request(...)  // общий сетевой стек для Java-resolver’ов
```

### 9.2 Потоковая модель внутри сессии

```text
I/O thread:  NetLayer → custom AVIO → demux → packet queues (video, audio) + packet ring
decode thread: video packets → decoder (hw/sw) → I420/NV12 frame ring (≤ 4)
               audio packets → decoder → swresample 48 kHz stereo f32/s16 → PCM ring (≤ 300 мс)
```

- YouTube adaptive (видео и аудио — разные URL): **два входа в одной сессии**, общий clock по PTS. Никакого remux во внешний pipe.
- Очереди ограничены по количеству и по длительности; при переполнении видео дропается самый старый кадр, а не растёт задержка.
- Audio clock — master; видео выбирается по PTS в момент отрисовки (как сделали DD в последнем релизе), опоздавшие кадры пропускаются.
- `interrupt_callback` libav смотрит на флаг сессии — `kill()` отменяет блокирующее чтение мгновенно.
- Packet ring: последние 10–30 с закодированных пакетов от keyframe с лимитом в байтах; `snapshot()` при уходе экрана, `open_replay()` при возврате. Seek внутри окна кольца — из памяти, без сети.
- Chunked ranges: для источников, которые раздают один длинный GET со скоростью битрейта (googlevideo `gir=yes` и подобные), чтение идёт запросами по 4–8 MiB с упреждением. Seek перестаёт ждать «досмотра» до точки.

### 9.3 Сборка FFmpeg

Свой статический FFmpeg (LGPL, без `--enable-gpl`), собирается в CI один раз на версию и кэшируется:

```text
--disable-everything --disable-network --disable-programs --disable-doc
--enable-static --disable-shared --enable-pic
decoders:  h264 hevc vp8 vp9 av1(через libdav1d) aac opus mp3 vorbis flac
demuxers:  mov matroska(webm) hls mpegts flv aac mp3 ogg
parsers:   h264 hevc vp8 vp9 av1 aac opus mpegaudio
bsf:       h264_mp4toannexb hevc_mp4toannexb aac_adtstoasc
filters:   нет (масштаб на GPU, ресемпл через swresample)
hwaccel:   d3d11va (Windows), vaapi (Linux), videotoolbox (macOS)
```

- DASH-манифесты: FFmpeg-демуксер требует libxml2, поэтому MPD разбирается в Rust (`dash-mpd` или свой минимальный парсер), сегменты подаются в libav как поток. YouTube обычные ролики идут отдельными adaptive-файлами и MPD не требуют — DASH нужен в основном для VK Video, поэтому делается в Этапе 5.
- Итоговая библиотека — одна `collins_media.{dll,so,dylib}` на платформу со всем внутри. Ориентир — 4–7 MiB на платформу до сжатия. Проверяется в CI (раздел 19).
- Платформы: windows-x64, windows-arm64, linux-x64, linux-arm64, macos-arm64, macos-x64.
- Лицензия: FFmpeg LGPL-2.1+, dav1d BSD; исходники нашего крейта открыты (GPL-3.0), конфигурация сборки FFmpeg и ссылка на точный исходник лежат в репозитории и в jar (`META-INF/licenses/`).

### 9.4 Hardware decode

- Политика по умолчанию — `auto`: пробуем hw для H.264/HEVC/VP9/AV1, если GPU умеет, иначе software. Первые ошибки hw в первые секунды → тихий переход на software для этой сессии (как у DD).
- Кадр из hw-поверхности копируется в NV12 (`av_hwframe_transfer_data`) — это быстро и одинаково для всех ОС.
- Zero-copy (D3D11 shared texture → GL, IOSurface → GL на macOS) — после стабильного релиза, опционально. У DD zero-copy тоже выключен по умолчанию.
- Выбор кодека в resolver’е учитывает, что умеет железо: если hw AV1 нет — для ≥1080p берём VP9 или H.264, а не грузим CPU software-AV1.

### 9.5 Выбор качества

Resolver возвращает все дорожки, `QualityPolicy` выбирает по:

- размеру экрана **на мониторе игрока** (проекция углов экрана, а не размер в блоках): экран 200×110 px не получает 1080p;
- capability клиента (hw-кодеки, лимит текстуры);
- профилю сети (relay → cap из конфига сервера);
- числу активных сессий (бюджет).

Смена качества — `set_track` в той же сессии со staged swap: старый кадр показывается до первого кадра новой дорожки.

## 10. Resolver chain

### 10.1 Порядок

1. Direct HTTP(S) файл или HLS — без запросов к платформам, только probe.
2. Share-ссылки (Яндекс Диск, Облако Mail.ru, Google Drive, Dropbox) → прямой URL.
3. In-process API-resolver’ы: VK Video, RuTube, Twitch, Kick, Vimeo.
4. YouTube: in-process extractor.
5. YouTube/прочее: yt-dlp fallback.
6. Типизированная ошибка. Скрытого перехода к полному скачиванию нет.

Независимые resolver’ы для одного URL стартуют со сдвигом 300–400 мс, первый успешный побеждает, остальные отменяются до старта.

### 10.2 YouTube

YouTube — гонка вооружений, поэтому три уровня:

1. **Серверный resolve** (основной для Relay): сервер держит yt-dlp, обновляет его админ командой `/collins tools update`, ошибки видны в админ-меню. Сервер обычно стоит вне РФ и не зависит от пользовательских сетей. Нужно проверить на Этапе 0, требует ли текущий yt-dlp внешний JS-runtime для YouTube; если да — это тоже серверная зависимость, а не клиентская.
2. **Клиентский in-process extractor**: NewPipeExtractor (GPL-3.0, совместим с лицензией Collins) — без subprocess, его сетевые запросы идут через наш `http_request`. Добавляет ~2–3 MiB, поэтому поставляется как опциональный модуль jar (`collins-youtube`), который можно выключить на серверах без YouTube.
3. **Клиентский yt-dlp**: только fallback, по умолчанию выключен. Версия зафиксирована в манифесте с SHA-256; скачивается по списку зеркал: Collins Relay текущего сервера → собственный хост Collins → GitHub. Никакого self-update во время игры.

Собственный хост Collins (сервер владельца проекта):

- `tools-manifest.json`: версии yt-dlp по платформам, размер, SHA-256, список зеркал; манифест подписан ключом Ed25519, публичный ключ вшит в jar — подменить манифест на зеркале нельзя;
- зеркало самих файлов yt-dlp (только того, что указано в манифесте);
- его же использует серверный `/collins tools update`;
- natives для воспроизведения там **не** лежат: они всегда в jar.

Хост стоит в Германии: GitHub с него доступен без проблем, зеркало обновляется надёжно. Доступность немецких хостингов из российских сетей проверяется на Этапе 0. Если она плохая, это затронет только докачку yt-dlp на клиенте, которая и так выключена по умолчанию: воспроизведению хост не нужен.

Ad-free: Collins берёт прямые media-форматы, рекламные вставки YouTube в них не попадают. Для Twitch переносится фильтрация stitched-рекламы из v1.

### 10.3 Общий результат

```text
MediaDescriptor
  mediaKey (стабильный: platform + id)
  title, author, thumbnailUrl, duration, isLive
  videoTracks[]  (codec, w, h, fps, bitrate, url, headers, range support)
  audioTracks[]  (codec, lang, bitrate, url)
  subtitles[], chapters[]
  expiresAt, refresh()
  netHints (platform, нужен ли referer, paced source)
```

Обязательно: singleflight на одинаковый ключ, ≤ 3 одновременных resolve, bounded кэш metadata с TTL, отдельная отмена, конечные retry с backoff, refresh подписанных ссылок до истечения, prefetch при приближении к экрану (≤ 3 одновременно).

## 11. Playback coordinator

Один `PlaybackCoordinator` на клиенте распределяет общий бюджет.

Состояния экрана:

| Состояние | Что держим |
|---|---|
| `ACTIVE` | сессия, decode, текстура, звук |
| `WARM` | сессия на паузе (сеть стоит), текстура, последний кадр |
| `REPLAY` | только snapshot packet ring + последний кадр; сессия закрыта |
| `EVICTED` | ничего, кроме thumbnail |

Правила:

- бюджеты считаются от RAM/VRAM машины (как `WarmParkPolicy` у DD), но с жёстким верхним пределом активных сессий: по умолчанию 3, на слабых машинах 1–2;
- одинаковый `mediaKey` + одинаковый timeline → **одна сессия на все экраны** (refcount); разные экраны получают одну текстуру;
- порядок проверок: дистанция → frustum → бюджет → decode/upload. Невидимый экран не декодирует;
- приоритет — по занимаемой площади на мониторе; дальние экраны получают меньшее качество или стоп-кадр;
- `WARM → REPLAY` через 15 с, `REPLAY → EVICTED` по TTL или давлению памяти;
- никаких `Thread.MAX_PRIORITY`; все очереди, карты и кэши с верхней границей;
- disconnect/смена сервера/смена мира — полная очистка всех сессий, текстур и источников OpenAL.

Состояние сессии:

```text
IDLE → RESOLVING → CONNECTING → BUFFERING → PLAYING ⇄ REBUFFERING
                                   PLAYING → SEEKING → BUFFERING
                                   * → ENDED | FAILED(reason) | CLOSED
```

Переходы типизированы, результат операции — `Completed / Retry(after) / SwitchProfile / SwitchTrack / Cancelled / Failed(reason)`. У каждой сессии свой cancellation token; глобальной отмены нет.

## 12. Рендер

```text
I420/NV12 planes (direct buffer)
  → persistently-mapped PBO ring (3 слота, fence) / unsynchronized map на GL 4.1
  → Y + U + V (или Y + UV) текстуры R8/RG8
  → fragment shader: YUV→RGB (BT.601/709, limited/full range из потока), brightness, fit/fill/stretch, letterbox
  → world quad / превью / PiP / fullscreen
```

- одна текстура на сессию; экран, превью меню, PiP и fullscreen читают её же, без копий кадра;
- upload только на render thread, только готового кадра, только если экран видим;
- во время seek/buffering/смены качества показывается последний валидный кадр;
- после своего рендера GL-state восстанавливается полностью;
- версии MC: Stonecutter-гейты. Для 1.21.x — свой `RenderType`/pipeline с YUV-шейдером; для 26.x — через актуальный `RenderPipeline`/`GpuDevice` API, прямые GL-вызовы только в изолированном upload-классе;
- изогнутые экраны по ступенькам/плитам — в Этапе 10 (у DD это свежая фича `1.10.0-preview.3`).

## 13. Звук

- OpenAL streaming source на сессию (не на экран): 4 буфера по 20–30 мс, PCM из ring сессии;
- несколько экранов с одной сессией — источник в ближайшем экране (или по одному источнику на экран с общими буферами, если экраны далеко друг от друга — решить на Этапе 3 замером);
- громкость: экран × локальная × категория Minecraft (свой `SoundSource` или `RECORDS`) × master;
- позиция — центр экрана, для больших экранов — ближайшая к игроку точка плоскости (как `SourcePlane` у DD);
- окклюзия: raytrace блоков между игроком и экраном раз в несколько тиков → EFX low-pass (`AL_LOWPASS_GAINHF`); реверберация: быстрая оценка замкнутости пространства → EFX reverb send. Это делает OpenAL Soft в native, без DSP-цепочки на JVM;
- HRTF — через настройку OpenAL Soft, которая уже есть в Minecraft (Directional Audio);
- audio position — master clock; underrun → `REBUFFERING`, PCM не копится бесконечно;
- alt-tab mute, глобальный mute, громкость до 200%.

## 14. Протокол и синхронизация

Протокол — в `collins-protocol`, общий для сервера и клиента. Свой бинарный codec (varint, явные id полей, лимиты длины) без kotlinx/protobuf-зависимостей; append-only; `enum.ordinal` на проводе запрещён.

### 14.1 Handshake

```text
HELLO (client → server)
  protocolMin, protocolMax, modVersion, loader, mcVersion
  locale
  capabilities: hwCodecs[], maxTexture, audio, relaySupport, nativeAvailable(+reason)
  memory class (low/mid/high), activeSessionLimit

WELCOME (server → client)
  negotiatedProtocol
  features[], permissions/capabilities игрока
  relay: {available, platforms[], publicUrl}
  limits: maxQualityByMode, maxScreens
```

### 14.2 Сообщения

- `SCREEN_SNAPSHOT` — только при входе в мир/измерение и при recovery;
- `SCREEN_UPSERT`, `SCREEN_REMOVED`;
- `PLAYBACK_CHANGED` (timeline: positionMs, serverTimeMs, paused, rate, loop, epoch);
- `PLAYLIST_CHANGED`;
- `OPEN_EDITOR_REQUEST` / `OPEN_EDITOR_RESPONSE`;
- `ACTION_REQUEST` / `ACTION_RESULT` (с `requestId`, `expectedRevision`, `CONFLICT`);
- `RELAY_TICKET_REQUEST` / `RELAY_TICKET`;
- `CLOCK_PING` / `CLOCK_PONG`;
- `WATCH_PARTY_*` (Этап 10);
- `CLIENT_REPORT` (duration, ошибка, нужна помощь relay).

У экрана: UUID, monotonic revision, dimension, bounds, facing, mode, access level, playback epoch. Лимиты размера на поле и пакет; битый пакет закрывает только этот обмен, не крашит игру и сервер.

### 14.3 Timeline и часы

- сервер хранит `basePositionMs`, `serverTimeMs`, `paused`, `rate`, `duration`, `loop`, `epoch`;
- клиент держит оценку смещения часов: несколько `CLOCK_PING/PONG` при входе, затем раз в 30–60 с; берётся медиана по выборкам с минимальным RTT;
- позиция считается локально; события шлются только на play/pause/seek/stop/смену медиа/переход плейлиста;
- коррекция дрейфа: до 80 мс — ничего, 80–400 мс — плавно (пропуск/повтор кадров, лёгкое изменение скорости аудио), больше — controlled seek с кулдауном;
- длительность сообщает первый клиент, который открыл медиа (как `REPORT_DURATION` у DD), сервер проверяет правдоподобность. Серверный yt-dlp/ffprobe ради длительности больше не нужен.

### 14.4 Режимы

- `LOCAL` — каждый смотрит сам, сервер хранит только URL и настройки;
- `SYNCED` — общий timeline, подходящие игроки подхватывают текущую позицию;
- `BROADCAST` — бесконечный loop, закрытый для изменений, cap качества;
- `WATCH_PARTY` (эфемерный поверх базового) — хост, ready-check, старт по готовности.

## 15. Интерфейс

Дизайн — The Projection Booth из `DESIGN.md`: графитовые непрозрачные панели, один индиго-акцент, без ванильных кнопок и неона. Свой лёгкий renderer виджетов поверх `Screen` API. Cloth Config удаляется; ModMenu — необязательная точка входа в локальные настройки.

### 15.1 Редактор экрана (`Shift + ПКМ`)

1. Raycast определяет `screenId`, клиент шлёт `OPEN_EDITOR_REQUEST`.
2. Сервер проверяет существование, дистанцию и права, отдаёт immutable DTO и список разрешённых действий.
3. Каждое изменение — `ACTION_REQUEST` с `expectedRevision`; устаревшая ревизия → `CONFLICT` + актуальное состояние.

Содержимое:

- превью (та же текстура, что на экране) или thumbnail;
- поле URL + поиск (YouTube / VK Video / RuTube) с подсказками;
- transport: play/pause/stop/seek, timeline с главами и превью при скрабе;
- громкость, радиус звука, качество, яркость, fit/fill/stretch;
- аудиодорожка (язык), субтитры;
- режим (LOCAL/SYNCED/BROADCAST), уровень доступа, плейлист (добавить/удалить/переставить, loop, auto-next);
- диагностика: resolver, кодек, hw/sw, битрейт, буфер, dropped frames, **сетевой профиль** (direct/resilient/proxy/relay) и причина выбора;
- удаление с подтверждением.

Шорткаты (как у DD): `Space`, `←/→` (±5 с, `Shift` ±15 с), `↑/↓` громкость, `M`, `0–9`, `F` fullscreen, `P` PiP.

Обычный игрок видит read-only состояние и локальные настройки (громкость, субтитры, mute). Кнопки, требующие прав, сервер даже не присылает.

### 15.2 Админ-меню `/collins menu`

- **Экраны** — список с миром, дистанцией, медиа, состоянием, зрителями;
- **Плейлисты** и **расписание**;
- **Relay** — включён ли, трафик, зрители, hit-rate, лимиты;
- **Инструменты сервера** — версия yt-dlp, последнее обновление, ошибки resolve;
- **Диагностика**.

### 15.3 Локальные настройки клиента

Включить/выключить экраны, громкость по умолчанию, mute при alt-tab, hw decode, максимум активных экранов, сетевой профиль и прокси (с проверкой «Проверить соединение» прямо в UI), акустика (выкл/базовая/полная), язык аудиодорожки по умолчанию, субтитры.

### 15.4 Команды

```text
/collins menu
/collins create <name>            (после выделения pos1/pos2 или с выделением в UI)
/collins remove <screen>
/collins url <screen> <url>
/collins play|pause|stop <screen>
/collins seek <screen> <time>
/collins mode <screen> local|synced|broadcast
/collins playlist ...
/collins relay status
/collins tools update|status
/collins reload
```

Те же server-side проверки, что и в UI; команда никогда не обходит права. Autocomplete и кликабельные ответы.

### 15.5 Права

```text
collins.screen.view / edit / create / delete / control
collins.screen.mode.broadcast
collins.playlist.manage
collins.relay.use          (по умолчанию true)
collins.relay.manage
collins.tools.manage
collins.admin.menu / reload / diagnostics
collins.limit.screens.<n>
```

LuckPerms через стандартные permissions без compile-зависимости; WorldGuard-уровни доступа (`Everyone / Region members / Locked`) — опциональная интеграция Этапа 10.

### 15.6 Локализация

RU и EN с первого дня, английский fallback для любой строки. Ошибки понятные и с действием: «YouTube недоступен напрямую — включите Relay на сервере или прокси в настройках».

## 15A. Личные экраны и приглашения без серверной части

Collins работает и там, где на сервере ничего не установлено, и в одиночной игре.

### 15A.1 Личный экран

- игрок ставит экран сам: смотрит на блок, `Shift + ПКМ` по пустой стене с предметом-маркером или командой `/collinsc screen create` → выделение двух углов → экран появляется только у него;
- воспроизведение идёт через тот же движок, что и серверные экраны: те же лимиты, coordinator, звук;
- экраны хранятся на клиенте: `config/collins/local-screens/<сервер или мир>.json` (ключ — адрес сервера или имя сохранения), максимум 32 экрана на мир;
- режим всегда LOCAL: таймлайн ведёт сам клиент, сервер о нём ничего не знает;
- редактор тот же, что у серверного экрана, только все действия выполняются локально, без пакетов.

### 15A.2 Приглашение через чат (сервер без Collins)

Игрок может предложить другим посмотреть то же самое, если сервер ничего не знает о Collins:

1. Хозяин экрана нажимает «Пригласить». Collins отправляет в обычный чат одну строку: человекочитаемый текст для всех (`[Collins] sawiq приглашает посмотреть: <название>`) плюс компактный токен `collins:v1:<base64url>`. В токене: id приглашения, URL, название, координаты и размер экрана, измерение, позиция ролика и время отправки по UTC.
2. Клиенты с Collins распознают токен и показывают **запрос**: кто приглашает, название, домен источника. Без нажатия «Смотреть» ничего не открывается и никуда не подключается.
3. Принявший получает у себя личный экран в тех же координатах, позиция ролика пересчитывается из времени отправки по системным часам. Синхронизация приблизительная (точность — расхождение системных часов, обычно меньше секунды), хозяин может отправить «пересинхронизировать».

Безопасность и стабильность:

- приглашения выключаемы одной настройкой; по умолчанию — только запрос, никогда не автозапуск;
- ссылка проходит ту же `MediaUrlPolicy` и проверку адреса в сетевом слое, что и серверные;
- для известных платформ (YouTube, VK Video, RuTube, Twitch, Kick, Vimeo) запрос обычный; для любого другого домена — отдельное предупреждение «этот сайт увидит ваш IP» и кнопка подтверждения, потому что ссылка от чужого игрока может быть IP-логгером;
- лимиты: не больше 1 запроса от одного игрока в 30 с, не больше 3 видимых запросов одновременно, чёрный список игроков;
- если на сервере есть Collins-плагин, токены в чате игнорируются: там работает серверный путь (15A.3);
- токен ограничен по длине (влезает в лимит сообщения 256 символов), невалидный токен молча игнорируется.

### 15A.3 Запрос на показ всем (сервер с Collins)

Если плагин на сервере есть, игрок без прав на серверные экраны может отправить **запрос на показ**: «хочу показать <ролик> на экране <имя> / в этом месте». Запрос видят игроки с правом `collins.share.approve`; одобрение превращает его в обычное действие над серверным экраном от имени одобрившего. Отклонённые и просроченные (5 минут) запросы исчезают. Лимит — 1 активный запрос на игрока.

## 16. Сервер

### 16.1 Paper / Folia

`SchedulerPort` с явным разделением:

```text
runGlobal / scheduleGlobal       — глобальное состояние плагина (GlobalRegionScheduler)
runRegion(world, chunk)          — блоки и экраны (RegionScheduler)
runEntity(player) / scheduleEntity — действия с игроком (EntityScheduler)
runAsync                         — resolve, relay, persistence
```

Callback после async возвращается в нужный region/entity контекст. `folia-supported: true` ставится только после прохождения одинаковых functional-сценариев на Paper и Folia.

### 16.2 Dedicated Fabric/NeoForge

Тот же `collins-server-core`, свой адаптер платформы. Вторая очередь (Этап 9).

### 16.3 Прокси-сети

Velocity и BungeeCord входят в первый релиз:

- **проверено 2026-10-03:** Velocity 4.2.0 и BungeeCord 26.1 сами пересылают канал `collins:main` в обе стороны, плагин на прокси для базовой работы не нужен. Сценарий «alpha → `/server beta` → `/server alpha`» на Paper 1.21.11 с Fabric-клиентом: на каждом сервере новый handshake и снимок экранов, экраны старого сервера пропадают, видео нового играет. Поэтому отдельные proxy-jar'ы выпускаются только когда появится то, что без прокси не сделать (общая сеть BROADCAST-экранов, права через LuckPerms на прокси);
- прокси-плагин пересылает Collins-пакеты между клиентом и backend-сервером и не ломает handshake при переходе между серверами;
- при переходе игрок получает `SCREEN_SNAPSHOT` нового сервера, все сессии старого закрываются;
- опционально — общая сеть экранов: BROADCAST-экран одного сервера транслирует тот же timeline на других (как сетевой fullscreen/watch party у DD);
- relay-тикеты выдаёт backend-сервер, прокси их не трогает;
- права через LuckPerms на прокси, если он есть.

### 16.4 Persistence

- versioned JSON, отдельные DTO;
- миграция из `screens.yml` и плейлистов v1 с бэкапом;
- запись: временный файл → flush → atomic move; coalesced save через 250–500 мс; snapshot снимается вне region thread;
- ошибки сохранения не проглатываются;
- repository-интерфейс позволяет позже добавить SQLite/MySQL на сервере. На клиенте БД нет.

## 17. Безопасность

URL (сервер и клиент проверяют независимо):

- только `https` и явно разрешённый `http`; `file`, `jar`, `ftp` и прочее запрещены (а у нашего FFmpeg сетевых и файловых протоколов просто нет);
- DNS разрешается **один раз в Rust-стеке**, проверяется (loopback, private, link-local, multicast, CGNAT), и соединение идёт **на проверенный IP** — нет окна DNS-rebinding между проверкой и подключением;
- каждый redirect проверяется заново, их число ограничено;
- лимиты размера manifest, ответа API и заголовков; connect/read/overall таймауты;
- allowlist доменов для custom URL по желанию админа;
- права проверяются до сохранения URL.

Relay:

- только HMAC-тикеты с коротким сроком, привязанные к игроку, экрану и mediaKey;
- relay ходит только к хостам, которые вернул серверный resolver, с той же SSRF-проверкой;
- rate limit, лимиты одновременных соединений, лимит кэша.

Инструменты и natives:

- natives в jar, распаковываются в `.minecraft/collins/native/<abi>/` с проверкой SHA-256 из манифеста внутри jar; atomic rename;
- yt-dlp (сервер и опциональный клиент) — версия и SHA-256 в манифесте; без self-update во время работы;
- подписанные URL и тикеты не пишутся в логи (query-string вырезается).

## 18. Распространение и лицензии

Артефакты релиза:

| Артефакт | Содержимое |
|---|---|
| `collins-fabric-<группа>-<ver>.jar` | клиент + dedicated server в одном jar, natives всех 6 платформ сжатые (xz/zstd), распаковываются только на клиенте и только для своей ОС |
| `collins-neoforge-<группа>-<ver>.jar` | то же для NeoForge |
| `collins-paper-<ver>.jar` | Paper/Folia/Purpur, сервер + встроенный relay; без natives; один jar на все версии |
| `collins-velocity-<ver>.jar`, `collins-bungee-<ver>.jar` | прокси |
| `collins-relay-<ver>.jar` / Docker | отдельный relay |

`<группа>` — диапазон версий Minecraft из раздела 19.1 (например `1.21.6-1.21.8`). На Modrinth и CurseForge одна версия файла помечается всеми версиями игры своей группы.

Если universal jar превысит цель из раздела 6 — natives для arm64-платформ выносятся в отдельные небольшие jar, которые ставятся по необходимости. Решение принимается по реальным размерам после Этапа 2.

Modrinth: в описании честно указать — какие домены и зачем вызываются, что natives (FFmpeg LGPL, dav1d) уже внутри jar и ничего не докачивается для воспроизведения, что yt-dlp на клиенте выключен по умолчанию, что relay включает админ сервера и он тратит его трафик, что телеметрии нет. Описание на английском и русском.

## 19. Матрица поддержки

Цель — **каждая** версия Minecraft от 1.21 до 26.4 включительно, на Fabric, NeoForge и Forge, с клиентом и dedicated server. Версия считается поддержанной только тогда, когда она собирается и проходит smoke test в CI; без этого она не появляется на странице мода.

| Слой | Targets |
|---|---|
| Minecraft | 1.21, 1.21.1 … 1.21.11, все 26.1.x, 26.2.x, 26.3.x, 26.4.x (по мере выхода) |
| Клиент | Fabric, NeoForge, Forge; Quilt — через Fabric-jar после smoke test |
| Dedicated mod-серверы | Fabric, NeoForge, Forge — тот же jar, что и клиент |
| Plugin-серверы | Paper и Purpur на всех версиях диапазона; Folia — на версиях, для которых Folia выпущена |
| Прокси | Velocity, BungeeCord — в первом релизе |
| ОС клиента | Windows x64/arm64, Linux x64/arm64, macOS arm64/x64 |
| Java | 21 на 1.21.x, 25 на 26.x |
| Forge | на версиях диапазона, для которых выпущен MinecraftForge; ForgeGradle, тот же общий код, что у NeoForge |

Stonecutter-матрица в одном `versions.json` (как у DD) вместо веток `1.21.11` и `26.1`. Ветки удаляются после переноса.

### 19.1 Группы версий

Отдельный jar на каждый патч не нужен: соседние патчи часто бинарно совместимы. Каждая группа — один Stonecutter-вариант, один jar на загрузчик, диапазон версий в `fabric.mod.json` / `neoforge.mods.toml`.

Стартовая гипотеза (проверяется на Этапе 1, при любом падении smoke test группа делится):

| Группа | Версии | Java |
|---|---|---|
| A | 1.21 – 1.21.1 | 21 |
| B | 1.21.2 – 1.21.3 | 21 |
| C | 1.21.4 | 21 |
| D | 1.21.5 | 21 |
| E | 1.21.6 – 1.21.8 | 21 |
| F | 1.21.9 – 1.21.10 | 21 |
| G | 1.21.11 | 21 |
| H | 26.1 – 26.1.x | 25 |
| I | 26.2.x | 25 |
| J | 26.3.x | 25 |
| K | 26.4.x | 25 |

Итого около 11 групп × 2 загрузчика = ~22 jar на релиз. Это нормально, если сборка и публикация полностью автоматические.

### 19.2 Где версии расходятся

Код, который зависит от версии Minecraft, живёт только в пакетах `compat` модуля `collins-client-mc` (и в серверном адаптере dedicated). Всё остальное (протокол, домен, coordinator, resolver’ы, JNI, модели UI) про Minecraft ничего не знает и компилируется один раз.

Известные швы, вокруг которых строятся compat-интерфейсы:

| Шов | Что меняется по диапазону | Интерфейс |
|---|---|---|
| Маппинги | 26.x не обфусцирован, Yarn для него нет | везде Mojang mappings (+ Parchment на 1.21.x) |
| Рендер мира | классический `RenderSystem`/шейдеры до 1.21.4 (в 1.21.2 менялась загрузка core shaders), `RenderPipeline`/`GpuDevice` с 1.21.5, извлечение `RenderState` с 1.21.6, дальнейшие изменения в 26.x | `WorldScreenRenderer`, `YuvTextureBackend` |
| GUI | с 1.21.6 `GuiGraphics` складывает в render state, отрисовка отложенная | `UiCanvas` (наш виджет-кит рисует только через него) |
| Ввод | сигнатуры событий клавиш/мыши в `Screen` менялись внутри 1.21.x | `InputAdapter` |
| Сеть | `CustomPacketPayload` одинаков по всему диапазону, регистрация в Fabric API/NeoForge отличается | `NetBridge` |
| Звук | OpenAL через LWJGL одинаков, доступ к `SoundEngine` и категории громкости — через mixin/accessor | `SoundBridge` |
| Ресурсы, тексты, keybinds | мелкие переименования | `McText`, `KeyBinds` |

Точные границы (например, на какой версии поменялся конкретный метод) фиксируются на спайке Этапа 1, а не по памяти.

Правила:

- `//?` условия Stonecutter разрешены только в `compat`-пакетах; CI падает, если они появились в другом месте;
- на каждый шов — один интерфейс и по реализации на «эпоху», а не условия, разбросанные по коду;
- mixin’ов минимум, каждый с явным диапазоном версий; предпочтение — событиям Fabric API / NeoForge;
- новая версия Minecraft добавляется строкой в `versions.json` + при необходимости новой реализацией шва; цель — порт за 1–2 дня после выхода стабильных Fabric API и NeoForge.

### 19.3 Сервер и прокси по версиям

- Paper-плагин один на весь диапазон: только публичный Paper API (Brigadier-команды через lifecycle API, plugin messaging, region/entity/global schedulers, события), никакого NMS. Собирается против минимальной версии API, smoke test на каждой версии сервера. Если какая-то версия Paper API ломает совместимость — выпускается второй jar, а не ветка;
- Folia — те же сценарии, что и Paper, на всех версиях, где Folia существует;
- Velocity/BungeeCord от версии Minecraft почти не зависят: один jar каждого.

### 19.4 Порядок освоения диапазона

1. Этап 1: спайк на трёх крайних точках — **1.21.1**, **1.21.11**, **последняя 26.x**. Пустой мод, который рисует YUV-квад в мире, открывает свой экран и проигрывает OpenAL-звук на обоих загрузчиках. Он определяет интерфейсы швов до того, как на них ляжет основной код.
2. Этапы 2–8: разработка на **1.21.11** (Fabric) как основной, CI с первого дня собирает 1.21.1 и 26.x, чтобы швы не «протекли».
3. Этап 9: добивка всех групп A–K и NeoForge.

## 20. Этапы

Каждый этап заканчивается проверяемым результатом. v1 остаётся рабочей до Этапа 11.

### Этап 0 — baseline (1 неделя)

- сохранить текущий незакоммиченный эксперимент (`RemuxStreamPipe`, `GpuTextureUploader` и правки `VideoPlayer`) в отдельную ветку, отметить тег v1;
- собрать набор тестовых URL: direct MP4/WebM, HLS VOD/live, YouTube (VOD, live, 4K, мультиязычное аудио), VK Video, RuTube, Twitch;
- замерить v1 **и** Dream Displays на одной машине: время до первого кадра, RAM/heap, CPU, потоки, dropped frames, размер jar + докачек;
- проверить из РФ-сети (и через РФ-VPS) реальную доступность googlevideo, Twitch, VK, RuTube, GitHub, Modrinth CDN и хоста проекта в Германии;
- замерить реальные битрейты YouTube/VK/Twitch по качествам для расчётов relay (8.4.1);
- проверить текущие требования yt-dlp для YouTube (нужен ли JS-runtime);
- описать протокол и формат хранения v1 для миграции.

Выход: таблица baseline в `docs/benchmarks/`.

### Этап 1 — фундамент

- новая Gradle-структура (раздел 7.1), version catalog, Stonecutter `versions.json` с группами из 19.1;
- переход на Mojang mappings (+ Parchment для 1.21.x);
- спайк совместимости (19.4): YUV-квад, свой экран, OpenAL-звук на 1.21.1, 1.21.11 и последней 26.x, Fabric и NeoForge; по итогам — интерфейсы швов и проверенные границы групп;
- `collins-protocol` + `collins-domain` с round-trip и malformed-input тестами;
- Rust workspace, сборка урезанного FFmpeg в CI для всех 6 платформ, кэш артефактов;
- CI-матрица: сборка, тесты, размер каждого артефакта, проверка «`//?` только в compat».

Выход: зелёная CI-матрица, спайк работает на трёх крайних версиях и двух загрузчиках, отчёт размера `collins_media` по платформам.

### Этап 2 — native core headless

- `collins-media`: NetLayer (rustls, keep-alive, ranges, redirects с проверкой, pinned DNS), custom AVIO, demux, video + audio decode, PCM resample, A/V clock;
- dual-input сессия (отдельные video/audio URL);
- seek, kill, close, ограниченные очереди, ошибки;
- packet ring + snapshot/replay;
- chunked ranges для paced-источников;
- headless-тесты на локальном HTTP-сервере с Range: обрывы, медленная сеть, redirect на private IP, битые файлы;
- CLI-харнесс `collins-media-bench`: открыть URL, измерить time-to-first-frame, CPU, память.

Выход: харнесс показывает первый кадр direct-файла ≤ 1 с и стабильную память на 60 минутах.

### Этап 3 — клиентский вертикальный срез (Fabric 1.21.11)

- JNI-обёртка, загрузка natives из jar с проверкой SHA-256;
- YUV-рендер с PBO ring, fit/fill, яркость;
- OpenAL streaming, позиционный звук, audio master clock;
- временная клиентская команда «показать URL на этом блоке» для проверки без сервера.

Выход: direct MP4 и HLS играют на экране в мире со звуком, без скачивания, A/V ≤ 40 мс.

### Этап 4 — сервер и протокол

- `collins-server-core`: экраны, плейлисты, timeline, права, delta events, ревизии;
- Paper/Folia адаптер с `SchedulerPort`;
- handshake, clock ping/pong, режимы LOCAL/SYNCED/BROADCAST;
- persistence JSON + миграция v1;
- integration-сценарии Paper и Folia.

Выход: два клиента смотрят один SYNCED-экран с расхождением ≤ 80 мс.

### Этап 5 — resolver’ы

- direct + share-ссылки (Яндекс Диск, Облако Mail.ru, Google Drive, Dropbox);
- VK Video (включая DASH через Rust-парсер MPD) и RuTube;
- YouTube: NewPipeExtractor через наш HTTP-стек, выбор форматов по `QualityPolicy`;
- Twitch (+ фильтр рекламы), Kick, Vimeo;
- singleflight, кэши с TTL, refresh ссылок, prefetch;
- серверный resolver + yt-dlp с pinned версией и `/collins tools update`.

Выход: весь набор тестовых URL из Этапа 0 играет; YouTube cold ≤ 2,5 с напрямую.

### Этап 6 — сеть для РФ и Relay

Этап делится на две части: 6a обязательна для релиза, 6b можно перенести после 1.0.

6a — сеть без relay:

- профили `resilient` и `proxy` (HTTP/SOCKS5, правила по хостам);
- проба доступности и автоматическая цепочка профилей;
- понятные ошибки с подсказкой, когда источник недоступен.

6b — relay:

- `collins-relay`: тикеты, кэш чанков, singleflight, read-ahead по timeline, статистика трафика и прогноз на месяц;
- лимиты relay: зрители, Мбит/с, месячный трафик, cap качества (по умолчанию 720p);
- работа за reverse proxy, multi-tenant ключи и квоты, Docker-образ, `docs/relay.md`;
- бенчмарк-relay на хосте проекта (закрыт allowlist’ом), замер реальных цифр для 8.4.1;
- встроенный relay в Paper-плагине и отдельный запуск;
- раздача pinned yt-dlp клиентам через relay.

Выход 6a: из РФ-сети VK Video и RuTube играют напрямую, YouTube играет через прокси из настроек Collins, а без прокси показывается понятная ошибка, а не зависание.

Выход 6b: из РФ-сети без VPN YouTube-ролик играет через relay; 10 зрителей SYNCED-экрана дают upstream ≈ 1× битрейт.

### Этап 7 — coordinator

- состояния ACTIVE/WARM/REPLAY/EVICTED, бюджеты от RAM/VRAM;
- общая сессия на одинаковый mediaKey;
- приоритет по площади на мониторе, quality по размеру экрана;
- полная очистка на disconnect/смене мира.

Выход: 100 экранов в мире, 3 активных; проход туда-обратно не растит память, потоки и native-хэндлы; возврат к экрану ≤ 150 мс.

### Этап 8 — UI

- виджет-кит Projection Booth (токены в `DESIGN.md` заполняются на этом этапе);
- редактор по `Shift + ПКМ`, превью, timeline, плейлист, диагностика с сетевым профилем;
- поиск YouTube/VK/RuTube;
- админ-меню (экраны, relay, инструменты), локальные настройки с проверкой прокси;
- RU/EN.

Выход: все действия из раздела 15 доступны без команд, права проверяются сервером, stale revision возвращает conflict.

### Этап 9 — версии и загрузчики

- NeoForge-клиент на всех группах;
- все группы A–K из 19.1: реализации швов для каждой эпохи рендера/GUI/ввода;
- dedicated server на Fabric/NeoForge (тот же jar);
- Paper/Purpur/Folia smoke на каждой версии диапазона;
- Velocity и BungeeCord: пересылка пакетов, переход между серверами, общая сеть BROADCAST-экранов;
- автоматическая публикация: одна запись на группу × загрузчик со всеми версиями игры группы.

Выход: на каждом патче от 1.21 до последней вышедшей 26.x клиент открывает мир с играющим экраном, dedicated server стартует, Paper/Folia проходят сценарии, переход между серверами через Velocity и BungeeCord не оставляет висящих сессий.

### Этап 8A — личные экраны и приглашения

- личные экраны с локальным хранением и редактором;
- чат-приглашения с токеном, запросом, предупреждением о стороннем домене и лимитами;
- запрос на показ всем через сервер с Collins и право `collins.share.approve`.

Выход: на ванильном сервере два игрока с Collins смотрят один ролик через приглашение, игрок без Collins видит только обычную строку чата; в одиночной игре личный экран работает без сервера.

### Этап 10 — паритет с Dream Displays

- субтитры (WebVTT + встроенные), главы, выбор аудиодорожки;
- PiP и fullscreen;
- watch party с ready-check;
- акустика (EFX окклюзия/реверберация);
- изогнутые экраны;
- WorldGuard-уровни доступа, расписание показов;
- hw zero-copy — опционально, только если замер показывает выигрыш.

### Этап 11 — rollout

- opt-in beta рядом с v1, импорт экранов и плейлистов;
- сравнение v1 / v2 / DD по метрикам раздела 6, результаты в описание релиза;
- телеметрии нет; диагностика только локально и по кнопке «скопировать отчёт»;
- удаление legacy media path после стабильного релиза.

## 21. Тесты и CI

Unit: state machine, timeline и clock offset, protocol codecs и лимиты, URL/redirect/DNS-политика, выбор resolver’а и дорожки, QualityPolicy, бюджеты coordinator’а, playlist-переходы, HMAC-тикеты relay.

Native (Rust, `cargo test`): локальный Range-сервер, обрывы и медленная сеть, seek, dual-input sync, replay из snapshot, kill из другого потока, отказ redirect’а на private IP, отсутствие утечек при 1000 open/close.

Integration: несколько экранов, отмена одной сессии без влияния на другие, очистка текстур/OpenAL/decoder, malformed/oversized пакеты, действие без прав, stale revision, Paper/Folia scheduling, relay с 10 клиентами.

Performance: time-to-first-frame, heap и native memory на сессию, время кадра render thread, задержка upload, audio underrun, dropped/late frames, 60 минут без роста памяти, 100 экранов в мире, disconnect/смена сервера.

CI:

- сборка каждой группы версий × загрузчик, Paper, Velocity, BungeeCord, relay;
- Rust + FFmpeg для 6 платформ, `cargo test` на каждой доступной архитектуре;
- проверка содержимого jar: нет JavaCV/JavaCPP/Kotlin/Cloth Config/SQLite, natives на месте, SHA-манифест совпадает;
- публикация размера каждого артефакта и сравнение с предыдущим релизом;
- smoke dedicated server на **каждом патче** диапазона (дёшево, headless);
- smoke клиента под xvfb (или через client gametest API Fabric, где он доступен): минимум одна версия каждой группы на каждом загрузчике, на релизе — каждый патч;
- Paper/Folia/Purpur smoke на каждой версии, Velocity/BungeeCord сценарий перехода между двумя backend;
- PR собирает только крайние группы (A, G, последнюю 26.x), полная матрица — на `master` и релизе, чтобы PR не ждали часами;
- релиз не публикуется, если хоть один заявленный target не собрался.

## 22. Критерии готовности v2

Collins v2 заменяет v1, только если:

- обычное воспроизведение никогда не пишет ролик на диск и не запускает subprocess;
- клиент ничего не скачивает из интернета для воспроизведения при первом запуске;
- очередь кадров ≤ 4 и одна 1080p сессия ≤ 64 MiB;
- render thread не делает сетевой, decode или блокирующий дисковый I/O;
- остановка одной сессии не влияет на другие; disconnect освобождает всё;
- direct-источник показывает первый кадр ≤ 1 с, YouTube cold ≤ 2,5 с, возврат к экрану ≤ 150 мс;
- A/V ≤ 40 мс, расхождение с сервером ≤ 80 мс;
- из РФ-сети VK Video и RuTube играют напрямую, YouTube — через прокси из настроек Collins (и через relay, если 6b вошёл в релиз), а недоступный источник даёт понятную ошибку;
- relay не открывает произвольные URL и не работает без валидного тикета;
- private/loopback URL и опасные redirect’ы блокируются, включая DNS-rebinding;
- битые пакеты не крашат клиент и сервер; действия без прав отклоняются; stale revision даёт conflict;
- Paper и Folia проходят одинаковые сценарии;
- каждый target из матрицы собирается и проходит smoke test;
- размеры jar в пределах раздела 6;
- длительная сессия без роста памяти, потоков и native-хэндлов.

## 23. Что сохранить из v1

- server-authoritative timeline;
- `Screen`/`ScreenState` как immutable значения;
- session ID / epoch против кадров старой сессии;
- bounded кэши metadata и singleflight;
- знание из `SecureTlsClient` (DoH, TLS-профиль) — в профиль `resilient`;
- фильтр рекламы Twitch из `TwitchHlsProxy`;
- resolver’ы VK Video и RuTube как источник знаний о форматах;
- формат `screens.yml` и плейлистов — как вход миграции.

## 24. Что удалить

- `VideoPlayer.playOnce()` и весь download/cache путь, `VideoCache` до 16 GiB, fallback на полное скачивание;
- `RemuxStreamPipe` и двойной FFmpeg remux/decode;
- JavaCV, JavaCPP, bytedeco FFmpeg, Cloth Config;
- пул из 60 кадров и `MAX_PRIORITY` потоки;
- глобальную отмену subprocess;
- серверные `FFprobeUtil`/`ToolsDownloader` ради длительности;
- полный snapshot раз в секунду и синхронную запись YAML;
- непроверенные загрузки `latest` executables;
- update checker из критического пути.

## 25. Риски и открытые вопросы

| Риск | Что делаем |
|---|---|
| YouTube меняет API, ломаются extractor’ы | три уровня resolve; серверный yt-dlp обновляет админ без релиза мода; быстрые патч-релизы для NewPipeExtractor |
| Хостинг не даёт второй порт для relay | отдельный `collins-relay` на любом VPS, общий секрет тикетов |
| Трафик relay дорогой для сервера | cap качества, лимиты зрителей, fan-out кэш, статистика в админ-меню |
| Блокировки в РФ меняются | профили и проба доступности, а не захардкоженные обходы; relay как гарантированный путь |
| Размер universal jar выше цели | вынести arm64 natives в отдельные jar; решение по замеру Этапа 2 |
| Рендер-API меняется между версиями | швы из 19.2, реализация на эпоху, smoke test каждого патча |
| Матрица 1.21–26.4 (~22 jar) съедает время на каждую фичу | код Minecraft только в `compat`, остальное компилируется один раз; PR собирают 3 крайние группы; полная матрица и публикация автоматические |
| Старые группы (1.21–1.21.4) тормозят новые фичи рендера | фича может быть недоступна на старой эпохе, если шов это явно говорит (например, zero-copy), но базовый playback и UI — везде |
| Folia выходит не для каждой версии | поддержка Folia = версии, где она существует; на странице это указано честно |
| hw decode нестабилен на части драйверов | auto с быстрым откатом на software, ручной выключатель |
| Собственный хост недоступен | клиенту для воспроизведения он не нужен (natives в jar); yt-dlp-зеркала идут списком, манифест подписан |
| Объём работы | паритет с DD — Этап 10, не блокер релиза; сначала скорость, стабильность и доступ из РФ |

| Админы ждут, что relay «бесплатный» | раздел 8.4.1 в документации, прогноз трафика в админ-меню, cap 720p и месячный лимит по умолчанию |

Открытых вопросов к владельцу проекта сейчас нет.
