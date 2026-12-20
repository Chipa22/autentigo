# autentigo

Сервис регистрации, входа и восстановления пароля. Пользователи хранятся в PostgreSQL. После входа сервис выдаёт три токена. Для запросов к [recepto](https://github.com/Chipa22/recepto) и [rajtigo](https://github.com/Chipa22/rajtigo) нужен `access_token`.

## Запуск через Docker Compose

В корне проекта скопируйте `.env.example` в `.env`. В PowerShell выполните `Copy-Item .env.example .env`, в Linux или macOS — `cp .env.example .env`.

Один раз создайте пару ключей P-256 с помощью OpenSSL.

```sh
openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:prime256v1 -out jwt-private.pem
openssl pkey -in jwt-private.pem -pubout -out jwt-public.pem
```

Перенесите содержимое файлов в `.env`, включая строки BEGIN и END. Внутри значения замените каждый перенос строки на `\n`.

| Переменная | Значение |
| --- | --- |
| `JWT_PRIVATE_KEY_PEM` | Содержимое jwt-private.pem. Закрытый ключ нужен только этому сервису |
| `JWT_PUBLIC_KEY_PEM` | Содержимое jwt-public.pem. Этот же открытый ключ укажите в двух других сервисах |
| `JWT_ISSUER` | Одинаковое значение во всех трёх сервисах. По умолчанию `autentigo` |
| `JWT_ACCESS_AUDIENCES` | Оставьте `api,internal`, если в остальных сервисах указано `JWT_AUDIENCE=api` |
| `JWT_ID_AUDIENCES` | Для локального запуска оставьте `web` |

Для регистрации и восстановления пароля нужен SMTP с обязательным STARTTLS (обычно порт 587). Заполните `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD` и `SMTP_FROM_ADDRESS` по настройкам своего почтового провайдера. Пример в файле не отправляет письма без действующей учётной записи. До первого запуска задайте пароли PostgreSQL в `POSTGRES_PASSWORD` и `POSTGRES_ADMIN_PASSWORD`.

```sh
docker compose up --build -d
docker compose logs -f app
```

Откройте [Swagger UI](http://localhost:8080/v1/docs/). По умолчанию PostgreSQL доступна на порту 5432. Если он занят, поменяйте `POSTGRES_PORT`. Таблицы создаются при запуске. Чтобы остановить сервис и сохранить данные, выполните `docker compose down`.

## Регистрация и вход

Сначала вызовите `POST /v1/users:requestRegistrationCode` с телом `{"email":"user@example.com"}`. Укажите свой адрес. Дождитесь письма и передайте шестизначный код строкой в `POST /v1/users`. Новый пароль должен содержать 8–128 кодовых точек Unicode и не состоять из одних пробелов.

Код регистрации и код восстановления независимы. Каждый действует 15 минут с выдачи, допускает 5 попыток и используется один раз. В течение минуты повторный запрос возвращает 200 без повторной отправки. После этой минуты новый код заменяет прежний. Ответ 200 на запрос кода не гарантирует доставку.

Токен доступа действует 15 минут. После сброса пароля все прежние refresh-токены этого пользователя отклоняются. После установки обновления токены обновления без версии перестают работать, пользователям потребуется войти заново.

```json
{"email":"user@example.com","password":"ЗаменитеНаСвойПароль123!","code":"123456"}
```

Сохраните `id` из ответа. Для входа отправьте только адрес и пароль в `POST /v1/sessions`, поместив их в поле `basic`.

```json
{"basic":{"email":"user@example.com","password":"ЗаменитеНаСвойПароль123!"}}
```

В Swagger нажмите **Authorize**, вставьте `access_token` без слова Bearer и запросите `GET /v1/users/{user}`. Вместо `{user}` укажите свой `id`. Чужой профиль недоступен.

Чтобы обновить сессию, вызовите `POST /v1/sessions:refresh` с заголовком `Authorization: Bearer <refresh_token>`. Для обычных запросов снова используйте новый `access_token`.

## Если забыли пароль

1. Отправьте `{"email":"user@example.com"}` в `POST /v1/users:requestPasswordReset`.
2. Введите код из письма и новый пароль в `POST /v1/users:confirmPasswordReset`. Пример тела запроса — `{"email":"user@example.com","code":"123456","new_password":"НовыйПароль123!"}`.
3. Войдите с новым паролем. Повторно использовать код нельзя.

## Сборка

Для сборки без Docker нужны JDK 21 и sbt 1.11.3. Команда `sbt app/assembly` создаёт JAR в `target/scala-3.9.0/`. При запуске без Compose передайте настройки через окружение процесса и задайте `POSTGRES_URL`, например `jdbc:postgresql://localhost:5432/autentigo`.

Основа — [ASHGOLDOFFICIAL/autentigo](https://github.com/ASHGOLDOFFICIAL/autentigo/tree/f5db580). В этой версии исправлены настройки JWT и сборка с нативными библиотеками Argon2. Лицензия приведена в [LICENSE](LICENSE).
