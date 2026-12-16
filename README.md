# TukangGo

On-demand home services for Malaysia: plumbers, electricians, cleaners, movers.

| Folder | What it is | Built with |
|---|---|---|
| `android/customer` | **TukangGo**: the customer app | Kotlin, Jetpack Compose |
| `android/worker` | **TukangGo Worker**: the worker app | Kotlin, Jetpack Compose |
| `android/core` | Code both apps share: Supabase client, models, map, chat, reports, notifications | Kotlin |
| `admin` | Admin and customer-service website | Next.js (React, TypeScript) |
| `supabase/customer` | **Customer project**: customer accounts + the marketplace (jobs, offers, tracking, chat, reviews) | Postgres (Supabase) |
| `supabase/worker` | **Worker project**: worker accounts + worker data (skills, GPS, wallet, notifications) | Postgres (Supabase) |

The two apps are separate (different package names, icons and Play Store listings) **and so are their accounts**: each app signs in to its own Supabase project. The same email can have a customer account and a separate worker account with different passwords, and neither project stores the other side's personal data.

```
                 CUSTOMER project                         WORKER project
Customer app ──▶ customer logins + profiles               worker logins + profiles   ◀── Worker app
Admin site  ──▶  marketplace: jobs, offers,   ◀─ trusts ─  skills, licences, online,
                 tracking, chat, reviews,      worker      GPS, wallet, notifications,
                 favourites, proof photos      logins      worker reports
                        │                                         ▲
                        └──── bridge_* calls (HTTP + shared secret) ┘
                              nearby workers, wallet credit, worker notifications
```

- The worker app signs in to the worker project, then uses that login to read **only its own** offers and jobs in the customer project (Supabase **Third-Party Auth → Custom OIDC**).
- The customer project asks the worker project for things it doesn't keep (who is online nearby, a worker's name when they accept, crediting the wallet) through `bridge_*` database functions protected by a shared secret.
- Names and phone numbers are copied onto the job when it's booked/accepted, so each side sees the other only for jobs they share.

---

## 1. Set up Supabase (about 20 minutes)

You need **two** Supabase projects (both fit the free plan, which allows 2 active projects).

### a. Customer project
1. Create a project (e.g. "TukangGo"). **Database > Extensions**: `pg_cron` and `http` are enabled by the SQL below.
2. **SQL Editor**: run `supabase/customer/migrations/20261213000001_customer_schema.sql`, then `…02_catalogue.sql`.
   (Upgrading the old single-project setup? Run `supabase/customer/upgrade-from-v1.sql` first. It moves old tables to a locked `legacy` schema; nothing is deleted.)

### b. Worker project
1. Create a second project (e.g. "TukangGo Worker").
2. **SQL Editor**: run `supabase/worker/migrations/20261213000001_worker_schema.sql`.

### c. Connect them
1. Pick a long random **bridge secret** (e.g. `openssl rand -hex 32`).
2. Worker project, SQL Editor: fill in and run `supabase/worker/settings.example.sql` (customer issuer + the secret's SHA-256).
3. Customer project, SQL Editor: fill in and run `supabase/customer/settings.example.sql` (issuers, worker URL/key, and the secret into Vault).
4. **Customer project > Authentication > Sign In / Providers > Third-Party Auth > Add provider > Custom OIDC**: issuer `https://<worker-ref>.supabase.co/auth/v1`.
5. **Worker project > the same page**: Custom OIDC with issuer `https://<customer-ref>.supabase.co/auth/v1` (lets the admin site read worker data).

### d. In both projects
1. **Authentication > Sign In / Providers > Email**: switch **Confirm email** off while testing.
2. **Authentication > Sign In / Providers > Phone**: turn it on. Every user must verify a mobile number by SMS code. For testing without Twilio, add test numbers such as `60123456789=123456` (placeholder Twilio values are fine for test numbers). Details and Google sign-in: [docs/phone-and-google-login.md](docs/phone-and-google-login.md).
3. **Project Settings > API**: copy the **Project URL** and **anon / publishable key** of each project.

### Make yourself an admin
Sign up in the customer app (or Authentication > Users > Add user in the customer project), then:

```sql
-- customer project
update public.profiles set role = 'admin'
where id = (select id from auth.users where email = 'you@example.com');
-- worker project (paste the same user id from the customer project)
insert into public.admins (id, note) values ('<customer-project user id>', 'me');
```

## 2. Google Maps key (optional, 5 minutes)

Without a key the apps show an OpenStreetMap map. Add a key only if you want the Google-styled map.

1. Go to [console.cloud.google.com](https://console.cloud.google.com), create a project and enable **Maps SDK for Android**.
2. Under **Credentials > Create credentials > API key**, create a key and restrict it to Android apps if you like.

## 3. Run the apps in Android Studio

1. Open the **`android`** folder in Android Studio (File > Open). Let Gradle sync. The first sync downloads the libraries and takes a few minutes.
   If Studio offers to upgrade the Android Gradle Plugin, that's fine to accept.
2. Copy `android/local.properties.example` to `android/local.properties` and fill in:
   ```
   SUPABASE_URL=https://<customer-ref>.supabase.co         # customer project
   SUPABASE_ANON_KEY=...
   WORKER_SUPABASE_URL=https://<worker-ref>.supabase.co    # worker project (used by the worker app)
   WORKER_SUPABASE_ANON_KEY=...
   MAPS_API_KEY=...            # optional
   GOOGLE_WEB_CLIENT_ID=...    # optional, shows "Continue with Google"
   ```
   Android Studio adds the `sdk.dir=` line itself.
3. **Device Manager**: create an emulator with a **Google Play** system image (needed for maps and GPS).
4. Pick **customer** in the run configuration dropdown and press Run. Then pick **worker** and press Run. Both apps install side by side.
5. Set a GPS position: the emulator's **⋮ > Location** panel. For example, search "SS2 Petaling Jaya" and press **Set location**.

### Try the whole flow

| Step | App | What to do |
|---|---|---|
| 1 | Worker | Create account → tick **Plumbing** → verify phone (test number) → switch **Online** |
| 2 | Customer | Create account (any email, even the same one: it's a separate project) → verify phone → **① set your location** on Home → **② Plumbing** → *Leaking pipe / tap* → move the price slider → Book now |
| 3 | Worker | The request shows the **area only** (no map, no address) and a 10-second timer (5 seconds once two workers have opened the same job) → **Accept** |
| 4 | Worker | Now the **full address**, the customer's name and phone appear → **Call customer** (this sets the job *on the way*) |
| 5 | Customer | Live map shows the worker coming, with distance and ETA |
| 6 | Worker | **Swipe to confirm arrival** → customer gets a "has arrived" notification |
| 7 | Worker | Start work → take a photo (the emulator camera has a test scene) or choose one from the gallery → **Upload photo & complete** |
| 8 | Worker | Wallet: earnings are available immediately |
| 9 | Customer | Sees the photo proof → rates, endorses, ticks **Add to favourites** |
| 10 | Customer | Home or Favourites → **Book again** → the worker sees **⭐ A returning customer favourited you** and gets 10 seconds alone |
| 11 | Either | ⚑ icon on the job → Report a problem → it appears on the admin site |

If nobody accepts within 2 minutes, the job switches to **No worker yet** and the customer is nudged to raise the offer.

Tip: one emulator is enough (both apps share its GPS). Use two emulators if you want the worker and customer in different places.

## 4. Run the admin / customer-service site

```bash
cd admin
cp env.example .env.local            # fill in both projects' URL + anon key (Windows: copy env.example .env.local)
npm install
npm run dev                          # open http://localhost:3000
```

Sign in with your admin account (customer project; also listed in the worker project's `admins` table). The site reads both projects:
- **Dashboard**: open reports, jobs in progress, jobs searching, completed today, workers online.
- **Reports**: a live queue with a browser notification for each new report. Open a report to see the job timeline, chat log, photo proof and payout. You can reply (the reply shows in the user's app), resolve or dismiss, hold or release the payout, and suspend users.
- **Jobs**: every job, with its detail page.
- **Users**: suspend or reinstate accounts, and approve worker licences. Licensed jobs such as power trip or gas top-up only reach workers whose licence you've approved.

## 5. Build APKs

Android Studio: **Build > Build App Bundle(s) / APK(s) > Build APK(s)**, or from the `android` folder:

```bash
./gradlew :customer:assembleDebug :worker:assembleDebug
# APKs: customer/build/outputs/apk/debug/  and  worker/build/outputs/apk/debug/
```

Before the Play Store, create your own signing key (Build > Generate Signed App Bundle).

## 6. Put it on GitHub

```bash
git init
git add .
git commit -m "TukangGo: customer app, worker app, admin site, Supabase backend"
git branch -M main
git remote add origin https://github.com/<you>/tukanggo.git
git push -u origin main
```

`.gitignore` already keeps `local.properties` and `.env.local` (your keys) out of Git.

---

## How the key rules work (all enforced on the server)

| Rule | Where |
|---|---|
| Workers see only the area (e.g. "SS2, Petaling Jaya") and a rounded location until they accept | `my_offers()` + RLS on `jobs` |
| Full address and live GPS unlock only for the assigned worker, and only while the job is active | RLS on `jobs`, `job_tracking` |
| First worker to accept wins; the others see "Another worker already took this job" | `accept_offer()` |
| Favourited (or requested) worker gets 10 s alone before other nearby workers see the job | `dispatch_job()` |
| Free plan: one active job per worker | `dispatch_job()`, `accept_offer()` |
| "Almost there" notification under 200 m, "Arrived" when the worker swipes | `update_job_tracking()`, `worker_update_status()` |
| A job can't be completed without a photo in storage | `complete_job()` |
| Earnings are credited to the worker wallet as available | `complete_job()` → `bridge_credit_job()` |
| A customer report on a finished job freezes the worker's payout until an admin releases it | `create_report()`, `admin_set_payout_hold()` → `bridge_set_payout_hold()` |
| No booking, going online or accepting until the phone is verified by SMS code | `require_customer()`, worker `require_worker()`, `accept_offer()` |
| Customer and worker accounts never mix: separate projects, and the marketplace tells logins apart by issuer | `is_customer_login()`, `current_worker()` |
| Only online, verified, nearby workers with the right skills/licences get offers | worker `bridge_nearby_workers()` |
| Chat and calling between customer and worker only work while the job is in progress (accepted / on the way / arrived / working) | `messages_send` policy (RLS on `messages`), customer `JobScreen`, worker `ActiveJobScreen` |
| Map shows only while a worker is matched and on the way (accepted / en route) | customer `JobScreen`, worker `ActiveJobScreen` |
| Price must stay inside the job's range; no match after 2 min → nudge to raise the offer | `request_job()`, `run_maintenance()`, `raise_offer()` |

Change timings in `supabase/customer/migrations/…01_customer_schema.sql` (search for `interval`), and the radius in `bridge_nearby_workers` (`p_radius_km`).

## Not built yet (planned)

- **Payments**: link a card, plus FPX via Stripe (PaymentIntent with manual capture) and payouts to workers via Stripe Connect. The wallet is already a ledger, ready for this.
- **Push when the app is fully closed** (Firebase Cloud Messaging). Today, notifications arrive while the app is open or in the background. The worker app stays alive while online.
- **Worker verification**: MyKad scan, face match, and licence upload inside the app (phone OTP is done). Today an admin approves licences on the Users page.
- Premium plan and the AI Smart Booking assistant, scheduled (future) bookings, and email/Telegram alerts for new reports.
- Rotating camera photos that are saved sideways (EXIF).
