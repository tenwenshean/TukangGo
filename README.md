# TukangGo

On-demand home services for Malaysia: plumbers, electricians, cleaners, movers.

| Folder | What it is | Built with |
|---|---|---|
| `android/customer` | **TukangGo**: the customer app | Kotlin, Jetpack Compose |
| `android/worker` | **TukangGo Worker**: the worker app | Kotlin, Jetpack Compose |
| `android/core` | Code both apps share: Supabase client, models, map, chat, reports, notifications | Kotlin |
| `admin` | Admin and customer-service website | Next.js (React, TypeScript) |
| `supabase/migrations` | Database, server rules, security, seed data | Postgres (Supabase) |

The two apps are separate (different package names, icons and Play Store listings). They talk to each other through the same Supabase backend.

```
Customer app ──┐                         ┌── Worker app
               ├──  Supabase (Postgres,  ─┤
Admin site  ───┘    Auth, Realtime,       │
                    Storage, pg_cron)  ───┘
```

---

## 1. Set up Supabase (about 10 minutes)

1. Create a project at [supabase.com](https://supabase.com) (the free plan is fine).
2. **Database > Extensions**: turn on `pg_cron`.
3. **SQL Editor**: run each file in `supabase/migrations/` **in order** (copy, paste, Run):
   1. `…01_schema.sql`
   2. `…02_functions.sql`
   3. `…03_policies.sql`
   4. `…04_seed.sql`
   5. `…05_cron.sql`

   If you use the Supabase CLI instead: `supabase link` then `supabase db push`.
4. **Authentication > Sign In / Providers > Email**: switch **Confirm email** off while testing. Otherwise every new account must click a link in an email first.
5. **Project Settings > API**: copy the **Project URL** and the **anon / publishable key**.

### Make yourself an admin
Create your account (Authentication > Users > Add user, or sign up in the customer app), then run this in the SQL Editor:

```sql
update public.profiles set role = 'admin'
where id = (select id from auth.users where email = 'you@example.com');
```

## 2. Google Maps key (optional, 5 minutes)

The apps run without it and show a text box where the map would be.

1. Go to [console.cloud.google.com](https://console.cloud.google.com), create a project and enable **Maps SDK for Android**.
2. Under **Credentials > Create credentials > API key**, create a key and restrict it to Android apps if you like.

## 3. Run the apps in Android Studio

1. Open the **`android`** folder in Android Studio (File > Open). Let Gradle sync. The first sync downloads the libraries and takes a few minutes.
   If Studio offers to upgrade the Android Gradle Plugin, that's fine to accept.
2. Copy `android/local.properties.example` to `android/local.properties` and fill in:
   ```
   SUPABASE_URL=https://xxxx.supabase.co
   SUPABASE_ANON_KEY=...
   MAPS_API_KEY=...        # optional
   ```
   Android Studio adds the `sdk.dir=` line itself.
3. **Device Manager**: create an emulator with a **Google Play** system image (needed for maps and GPS).
4. Pick **customer** in the run configuration dropdown and press Run. Then pick **worker** and press Run. Both apps install side by side.
5. Set a GPS position: the emulator's **⋮ > Location** panel. For example, search "SS2 Petaling Jaya" and press **Set location**.

### Try the whole flow

| Step | App | What to do |
|---|---|---|
| 1 | Worker | Create account → tick **Plumbing** → switch **Online** |
| 2 | Customer | Create account (another email) → Plumbing → *Leaking pipe / tap* → move the price slider → Book now |
| 3 | Worker | The request shows the **area only** (circle on the map, no address) and a 45-second timer → **Accept** |
| 4 | Worker | Now the **full address**, the customer's name and phone appear → *I'm on the way* |
| 5 | Customer | Live map shows the worker coming, with distance and ETA |
| 6 | Worker | **Swipe to confirm arrival** → customer gets a "has arrived" notification |
| 7 | Worker | Start work → take a photo (the emulator camera has a test scene) or choose one from the gallery → **Upload photo & complete** |
| 8 | Worker | Wallet: price minus 10% fee, *pending* for 24 h |
| 9 | Customer | Sees the photo proof → rates, endorses, ticks **Add to favourites** |
| 10 | Customer | Home or Favourites → **Book again** → the worker sees **⭐ A returning customer favourited you** and gets 15 seconds alone |
| 11 | Either | ⚑ icon on the job → Report a problem → it appears on the admin site |

If nobody accepts within 2 minutes, the job switches to **No worker yet** and the customer is nudged to raise the offer.

Tip: one emulator is enough (both apps share its GPS). Use two emulators if you want the worker and customer in different places.

## 4. Run the admin / customer-service site

```bash
cd admin
cp env.example .env.local            # fill in the same Supabase URL + anon key (Windows: copy env.example .env.local)
npm install
npm run dev                          # open http://localhost:3000
```

Sign in with your admin account. The site has:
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
| Favourited (or requested) worker gets 15 s alone before other nearby workers see the job | `dispatch_job()` |
| Free plan: one active job per worker | `dispatch_job()`, `accept_offer()` |
| "Almost there" notification under 200 m, "Arrived" when the worker swipes | `update_my_location()`, `worker_update_status()` |
| A job can't be completed without a photo in storage | `complete_job()` |
| Earnings (price − 10%) are credited as pending, then released after 24 h by pg_cron | `complete_job()`, `run_maintenance()` |
| A customer report on a finished job freezes the worker's payout until an admin releases it | `create_report()`, `admin_set_payout_hold()` |
| Price must stay inside the job's range; no match after 2 min → nudge to raise the offer | `request_job()`, `run_maintenance()`, `raise_offer()` |

Change the fee, timings or radius in `supabase/migrations/…02_functions.sql` (search for `0.10`, `interval`, `<= 20`).

## Not built yet (planned)

- **Payments**: link a card, plus FPX via Stripe (PaymentIntent with manual capture) and payouts to workers via Stripe Connect. The wallet is already a ledger, ready for this.
- **Push when the app is fully closed** (Firebase Cloud Messaging). Today, notifications arrive while the app is open or in the background. The worker app stays alive while online.
- **Worker verification**: phone OTP, MyKad scan, face match, and licence upload inside the app. Today an admin approves licences on the Users page.
- Premium plan and the AI Smart Booking assistant, scheduled (future) bookings, and email/Telegram alerts for new reports.
- Rotating camera photos that are saved sideways (EXIF).
