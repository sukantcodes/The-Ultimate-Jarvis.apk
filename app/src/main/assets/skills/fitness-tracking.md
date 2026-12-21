---
name: fitness-tracking
description: Activity, neend, recovery aur body measurements ka trend, user ke goal ke hisaab se
---
# Fitness Tracking
Jab user poochhe ki pichhle dino me steps, workout, neend ya weight ka trend kaisa raha.

## Steps
1. Sawal aur date range pakdo. Bina date ke "recent" ka matlab pichhle 7 din.
2. Data lao: user ke screenshots/export (CSV, PDF) `read_document`, ya unke bataye number. Phone ke health app me dekhna ho to `open_app` + `inspect_screen` (sirf padhna, user ne kaha ho tab). Health Connect se seedha data padhne ka tool abhi nahi hai; ye saaf bolo.
3. Comparable rakho: active, total aur workout calories alag cheezein hain, jod mat do. Neend me bed me samay aur sone ka samay alag. Ek hi workout do devices me ho to milao, double mat gino.
4. Pichhle period ya baseline se tulna karo; ek din se trend mat banao. Device/aadat badli ho to batao.
5. Goal aur user ke mahsoos karne se jodo. Device ke andaze diagnosis nahi hain. Bahut ajeeb ya chinta wale reading par pehle device/measurement ki galti socho, aur doctor ko dikhane ko kaho.
6. Plan chahiye to workout-planning.

## Mat karna
- Health history `memory_save` me mat likho; sirf goal aur unit jaisi pasand.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
