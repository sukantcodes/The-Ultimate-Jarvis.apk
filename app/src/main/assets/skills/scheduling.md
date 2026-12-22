---
name: scheduling
description: Meeting ka samay nikalna (time zone, free slot, options). Calendar me event banana/badalna ho to google-calendar-planner
---
# Scheduling
Jab user meeting/call ka samay tay karna, free slot dhoondhna ya invite banwana chahe. (Apna calendar kholne/bharne ke liye google-calendar-planner.)

## Steps
1. Zaroori jaanchein: kaun-kaun, kitni der, tarikh ki seema, har ek ka time zone, kaam ke ghante, aana-jaana ka samay. Meeting jahan hoti hai us jagah ka time zone; safar ke dauraan manzil ka.
2. Calendar padhne ke liye `open_app` Google Calendar + `inspect_screen` (sirf dekhna). Jo calendar padha nahi gaya use "free" mat maano aur saaf batao kaun sa check nahi hua. Tentative aur hold ko takraav maano.
3. 2-3 chalne layak samay do, har ek ke local time me (IST aur samne wale ka). Daylight saving badalne wali tarikhon par dhyan.
4. Event/invite banana ho to google-calendar-planner ke tareeke se. Sirf samay dhoondhna = book karne ki ijaazat nahi. Bina kehe koi event ya invite ya badlaav nahi.
5. Doosre ko samay chunne dena ho to Calendly jaisa booking link user ka apna ho to wahi; warna 2-3 options mail/message ke draft me.
6. Pakka hone par yaad dilane ko `clock_set_alarm` (AM/PM andaza nahi).

## Mat karna
- Samne wale ke guest list me khud ko ya kisi ko mat joddo jab tak user na kahe.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
