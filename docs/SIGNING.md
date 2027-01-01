# Подпись приложения

## Текущая конфигурация

| Параметр | Значение |
|---|---|
| Корневой CA | `CN=Erech14 Root CA, O=Erech14, C=RU` |
| Сертификат подписи | `CN=FreeMusical, O=FreeMusical, C=RU` |
| Издатель | `Erech14 Root CA` |
| Алгоритм | RSA 4096, SHA-256 |
| Срок действия | 30 лет (до 2056 года) |
| Хранилище | PKCS12, alias `upload` |
| Цепочка в хранилище | приложение → корневой CA (2 сертификата) |

Сертификат приложения выпущен вашим CA, но Android не проверяет CA-цепочку при
установке APK: для системы якорем доверия является сам сертификат подписи (leaf).
AGP/apksigner записывают в APK только этот сертификат, поэтому корневой CA в APK
не попадает и для установки не нужен. Цепочка из двух сертификатов хранится в
`.p12` и видна в `keytool`/`openssl`.

Отпечатки SHA-256:

```
FreeMusical:     4E:16:26:D1:AE:DA:A6:C7:41:DA:AA:A1:99:B7:F6:87:
                 59:FB:9E:94:6B:DA:94:DC:2C:80:4B:35:93:B5:CA:4C
Erech14 Root CA: 46:BC:34:33:51:A6:D1:45:7E:40:CB:25:D1:41:6B:
                 CC:B2:C0:D0:23:B9:29:D0:2E:71:B6:AC:30:C5:9F:9A:1A
```

## Где лежат файлы

Секреты намеренно вынесены за пределы репозитория:

```
~/.config/freemusical/signing/
├── freemusical-release.p12        # ключ подписи + цепочка (нужен для сборки)
├── freemusical-release.crt        # сертификат приложения
├── freemusical-release-chain.pem  # цепочка приложение + CA
├── freemusical-ca.crt             # корневой CA (можно распространять)
├── freemusical-ca.key             # приватный ключ CA (хранить отдельно!)
├── credentials.txt                # пароли (chmod 600)
└── legacy/                        # архив старого ключа my-upload-key.jks
```

`freemusical-ca.key` и `credentials.txt` — самые чувствительные файлы. Приватный ключ CA
лучше держать офлайн (отдельный носитель), а в рабочей папке оставлять только `.p12`
и пароль к нему.

## Как собирается release

`app/build.gradle.kts` читает параметры в таком порядке:

1. переменные окружения `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`;
2. файл `keystore.properties` в корне проекта (в git не попадает);
3. если ничего не задано — собирается `app-release-unsigned.apk`.

Локальный `keystore.properties` уже создан:

```properties
storeFile=/home/erech14/.config/freemusical/signing/freemusical-release.p12
storePassword=<пароль>
keyAlias=upload
keyPassword=<пароль>
```

Сборка:

```bash
./gradlew assembleRelease
```

Проверка подписи:

```bash
$ANDROID_HOME/build-tools/<version>/apksigner verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

## Подпись в GitHub Actions

В `Erech14/FreeMusical` каждый push в `main` запускает Android CI Build. Приватный `Erech14/FreeMusical-private` также сохраняет собственную подпись тем же сертификатом.
Для ручной сборки выберите Actions → Android CI Build → Run workflow → main.
После успешной проверки скачайте артефакт **release-apk** и извлеките `app-release.apk`.
Срок хранения артефакта составляет 14 дней. Для обновления установленной release-версии
используйте именно этот APK. Артефакт `unsigned-apk` нужен только для передачи на этап подписи.

Сборка Gradle и тесты работают на JDK 21 без доступа к ключу. Отдельная задача
`sign` запускается на чистом runner без checkout и подписывает APK через `apksigner`.
Она проверяет идентификатор пакета и SHA-256 сертификата FreeMusical перед выгрузкой.
Для pull request запускаются только JVM-тесты (`testDebugUnitTest`) без сборки APK.

В каждом репозитории отдельное окружение GitHub Actions `android-signing` разрешено только для ветки `main`.
В нём хранятся секреты `KEYSTORE_BASE64` (содержимое файла .p12 в Base64),
`KEY_ALIAS`, `STORE_PASSWORD` и `KEY_PASSWORD`. Храните резервную копию ключа
и паролей отдельно от GitHub. Не добавляйте их в Git, логи и артефакты.
Проверяйте изменения в .github/workflows перед слиянием в main.

## Важно: смена ключа подписи

Android не даёт обновить приложение, подписанное другим ключом. После перехода на новый
сертификат:

- уже установленные версии **не обновятся** поверх — потребуется удалить приложение и
  установить APK заново (данные приложения при удалении теряются);
- перед публикацией нужно поднять `versionCode`/`versionName`;
- старые APK в GitHub Releases остаются подписаны старым (скомпрометированным) ключом;
- если приложение когда-нибудь попадёт в Google Play с Play App Signing, менять ключ нужно
  через процедуру Play Console, а не выпуском APK с новым ключом.

Старый ключ `my-upload-key.jks` лежал в публичном репозитории вместе с base64-копией и
паролем `android`, поэтому считается скомпрометированным. Он сохранён только в
`legacy/` для истории и не должен использоваться для новых релизов.

## Ротация сертификата

### Новый сертификат от того же CA

```bash
cd ~/.config/freemusical/signing

openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:4096 \
  -aes-256-cbc -out freemusical-release.key
openssl req -new -key freemusical-release.key -sha256 \
  -subj "/C=RU/O=FreeMusical/CN=FreeMusical" -out freemusical-release.csr

cat > leaf-ext.cnf <<'EOF'
basicConstraints=critical,CA:FALSE
keyUsage=critical,digitalSignature,keyEncipherment
extendedKeyUsage=codeSigning
subjectKeyIdentifier=hash
authorityKeyIdentifier=keyid,issuer
EOF

openssl x509 -req -in freemusical-release.csr \
  -CA freemusical-ca.crt -CAkey freemusical-ca.key -CAcreateserial \
  -days 10950 -sha256 -extfile leaf-ext.cnf -out freemusical-release.crt

cat freemusical-release.crt freemusical-ca.crt > freemusical-release-chain.pem

openssl pkcs12 -export -inkey freemusical-release.key \
  -in freemusical-release-chain.pem -name upload \
  -out freemusical-release.p12
```

Пароль `.p12` нужно обновить в `keystore.properties`.

### Новый корневой CA

Повторите генерацию CA (`openssl genpkey` + `openssl req -x509 -new`) с нужным CN,
затем выпустите новый сертификат приложения и пересоберите `.p12`. Не забудьте
обновить отпечатки в этом файле.
