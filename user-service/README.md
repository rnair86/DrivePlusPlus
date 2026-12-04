# user-service

Students, instructors, and login. Listens on port 8080. Swagger UI is at <http://localhost:8080/q/swagger-ui/>.

## First admin

On startup, if the account table is empty and both settings below are set, the service creates one active admin. No credential is built into the code.

| Environment variable           | Setting                         |
| ------------------------------ | ------------------------------- |
| `DPP_BOOTSTRAP_ADMIN_EMAIL`    | `dpp.bootstrap.admin.email`     |
| `DPP_BOOTSTRAP_ADMIN_PASSWORD` | `dpp.bootstrap.admin.password`  |

- Missing or blank values on an empty table: no admin is created and a warning is logged. The warning never contains the values.
- Table not empty: the settings are ignored and no account is touched.
- Several replicas starting together are safe. A database lock lets one of them create the account.
- After the first start, remove both variables from the deployment. They have no effect once an account exists.

For the local Compose stack, export both before `docker compose ... up`. Compose passes them to the container, and passes empty values if they are not exported.

Login:

```shell
curl -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d "{\"email\":\"<DPP_BOOTSTRAP_ADMIN_EMAIL>\",\"password\":\"<DPP_BOOTSTRAP_ADMIN_PASSWORD>\"}"
```

### Installations that used the old default

Earlier versions created `admin@driveplusplus.com` with the password `testPassword`. Startup does not change that account, so rotate it by hand. Connect to the identity database (local Compose example):

```shell
docker exec -it dpp_postgres psql -U identity -d identity
```

Then set a new password. `\prompt` shows what you type, so run this only on a private terminal.

```sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;
\prompt 'New password: ' pw
UPDATE user_accounts SET password_hash = crypt(:'pw', gen_salt('bf', 10)) WHERE email = 'admin@driveplusplus.com';
```

Confirm that `testPassword` no longer logs in and the new password does.

A successful login returns a JWT. Every other `/api/v1` call needs that token:

```shell
curl http://localhost:8080/api/v1/students -H "Authorization: Bearer <token>"
```

In Swagger UI, execute login, copy the token, open **Authorize**, and paste the raw token. Do not type `Bearer` in front of it. Swagger adds that prefix.

The other services verify this token with the public key in `dpp-commons`. After creating a new private key, regenerate that public key and rebuild every service:

```shell
openssl pkey -in src/main/resources/privateKey.pem -pubout -out ../dpp-commons/src/main/resources/publicKey.pem
```

## JWT signing key

Login signs the token with `smallrye.jwt.sign.key.location=privateKey.pem`. That file must be a PKCS#8 PEM private key at `src/main/resources/privateKey.pem`. `*.pem` is gitignored, so a new checkout does not have it. Without the file, login returns 500 (`MalformedURLException: no protocol: privateKey.pem`).

Generate one, then rebuild the service:

```shell
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out src/main/resources/privateKey.pem
```

Run that command from the `user-service` directory. For the Docker image, rebuild after the file exists:

```shell
./gradlew :user-service:quarkusBuild -x test
docker compose -f local/docker-compose.services.yml up -d --build user-service
```
