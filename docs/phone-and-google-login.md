# Phone verification (SMS) and Google sign-in

Both apps work like this (each in **its own** Supabase project: customer app → customer project, worker app → worker project):

1. Sign in with **Google** or **email + password**.
2. Worker app only: a Google sign-up picks the work it does (Plumbing, Cleaning, …).
3. **Everyone must verify a Malaysian mobile number** with a 6-digit SMS code before they can use the app.
   The server enforces this too: booking, going online and accepting jobs are refused until the phone is verified.

Nothing below is needed to *build* the apps, but SMS must be set up before anyone can get past step 3.

---

## 1. Database

Phone verification is built into both schemas (`supabase/customer/...` and `supabase/worker/...`). Nothing extra to run.

## 2. SMS codes (required)

Supabase sends the codes through an SMS provider. Twilio is the usual choice and has a free trial.

1. **Twilio**: sign up at twilio.com. From the Console, copy the **Account SID** and **Auth Token**,
   and create a **Messaging Service** (or buy a number). Trial accounts can only text numbers you verify in Twilio first.
2. **In both projects: Supabase dashboard > Authentication > Sign In / Providers > Phone**:
   - Turn on **Enable phone provider**.
   - SMS provider: **Twilio**. Paste the Account SID, Auth Token and Messaging Service SID.
   - Save.

### Testing without sending real SMS

In the same Phone provider page (in each project), fill **Test phone numbers and OTPs**, e.g.

```
60123456789=123456
```

Then in the app enter `012-345 6789` and the code `123456`. No SMS is sent and nothing is charged.
Supabase still asks for SMS provider details before it saves the Phone provider, so fill in the Twilio fields too.

## 3. Google sign-in (optional)

The "Continue with Google" button appears only when `GOOGLE_WEB_CLIENT_ID` is set in `android/local.properties`.

### a. Google Cloud console (console.cloud.google.com > APIs & Services)

1. **OAuth consent screen**: create it (External), add your email as a test user while testing.
2. **Credentials > Create credentials > OAuth client ID > Web application**.
   Copy its **Client ID** and **Client secret**. This is the one used everywhere below.
3. **Credentials > Create credentials > OAuth client ID > Android**, twice:

   | Package name | SHA-1 |
   |---|---|
   | `my.tukanggo.customer` | your signing key's SHA-1 |
   | `my.tukanggo.worker` | your signing key's SHA-1 |

   Get the debug key's SHA-1 with:
   ```powershell
   . .\.devtools\env.ps1; keytool -list -v -keystore .devtools\android-user\debug.keystore -alias androiddebugkey -storepass android
   ```
   (If you build with Android Studio instead, the debug key is `%USERPROFILE%\.android\debug.keystore`.)
   Add the release key's SHA-1 too before publishing to the Play Store.

### b. In both projects: Supabase dashboard > Authentication > Sign In / Providers > Google

- Turn on **Enable Sign in with Google**.
- **Client IDs**: the Web client ID.
- **Client Secret**: the Web client secret.
- Save.

### c. The apps

Add to `android/local.properties`:

```
GOOGLE_WEB_CLIENT_ID=1234567890-abc123.apps.googleusercontent.com
```

and rebuild both apps.

## How Google accounts get a role

- **Customer app**: signs in to the customer project; a new Google account becomes a customer.
- **Worker app**: signs in to the worker project; a new Google account is a worker and is asked which work it does.
- The same Google account can be used in both apps: it becomes two separate accounts, one per project.
