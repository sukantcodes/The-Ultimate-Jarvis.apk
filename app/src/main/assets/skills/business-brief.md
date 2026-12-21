---
name: business-brief
description: Ek business ke liye chhota brief: aaj ka ek dated finding aur ek agla kadam, Instagram/mail/ads se
---
# Business Brief
Jab user poochhe "aaj dukaan/business me kya dekhna chahiye" ya roz ka brief chahe.

## Steps
1. Setup yaad se: business ka naam, kaun-kaun si cheezein dekhni hain (Instagram page, Gmail ki customer mails, ads, orders). `memory_search` se pichhla setup.
2. Data lo: Instagram ke liye instagram-assistant ka tareeka (`open_app` + `inspect_screen`, sirf padhna); mail ke liye `search_gmail` (unread, customer, order); jo user ne diya (sheet/screenshot) `read_document`.
3. Chuno EK sabse zaroori finding (ek tarikh ke saath, jaise "kal 3 naye comments par jawab nahi diya"), aur EK agla kadam jo user aaj kar sake.
4. Brief 3-5 line me bolo, sabse zaroori pehle. Number sirf wahi jo asli source se dekhe.
5. Roz ke liye `clock_set_alarm` lagao jab user chahe; apne aap roz nahi chalega, ye saaf batao.

## Mat karna
- Jo data nahi mila (ads/orders ka connection nahi) usko "sab theek hai" mat bolo; kaho "ye mujhe dikhta nahi".
- Customer ke private details bahar mat bhejo.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
