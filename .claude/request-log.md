# TukangGo – what you've asked for (newest last)

Short log kept by Claude so you can ask "what did I do previously?". One line per request, with status.

## 2026-12-12
- Reviewed the project handed over from another session. (done)
- Set up a real demo: Supabase backend, JDK + Android SDK + emulator, all inside `D:\download\SFunnel\.devtools`. (done)
- Git: init, commit and push to github.com/tenwenshean/TukangGo. (done, by you)
- Phone OTP verification for both apps + Google sign-in (Google needs your keys). (done)
- Agent split: one agent for the worker app, one for the customer app. (done)
- Maps only while a worker is matched and on the way. (done)
- Free OTP testing: test phone numbers instead of Twilio. (done)
- Emulator uses your PC keyboard. (done)
- Booking map kept for all services; then moved location to the Home page as step 1 before choosing a service. (done)
- Customer and worker fully separated: two Supabase projects, separate logins and data, linked by a secure bridge. (done; not committed)

## 2026-12-16
- Start the emulator so you can test. (done)
- Worker wallet: remove the 10% fee paragraph; show nobody, not even admin. (done; installed 16 Dec)
- Offers: 10 s to accept; cut to max 5 s once 2+ workers open the same job. (done; installed 16 Dec)
- After accepting: "Call customer" instead of "I'm on the way"; calling sets on the way; then swipe to arrive. (done; installed 16 Dec)
- Fix the GPS map (real map without a Google key) for customer and worker. (done; installed 16 Dec)
- In-app live chat only during the job; no SMS shortcuts; no contact after the job ends. (done; installed 16 Dec)
- Photo proof: don't lose your place after the camera; then "Upload photo & complete job". (done; installed 16 Dec)
- Completing a job: price minus 10% goes straight to "Available to withdraw". (done; installed 16 Dec)
- Admin agent that remembers your requests and answers "what did I do previously?" briefly. (done)
- Asked what changed since the last message; map wasn't showing because the emulator had the old build; reinstalled, map now works. (done)
- Prepare everything for a commit (you commit yourself) + admin recap of changes. (done: staged, message ready)
