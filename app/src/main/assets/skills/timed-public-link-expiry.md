---
name: timed-public-link-expiry
description: Website/file ka public link ek tay samay par band ho jaye, aur band hua ya nahi ye jaanchna
---
# Timed Public Link
Jab user kahe "ye link 1 ghante baad band ho jaye" ya "kuch der ke liye share karo".

## Steps
1. Jo cheez share karni hai wo phone par chal rahi ho (`preview_start` se website ya server). Phir `port_forward_start` (port ya name, `minutes` = kitne minute) se link banao. Isme band hone ka samay link ke saath hi jura hai, alag scheduler par nirbhar nahi.
2. User ko link aur band hone ka samay batao. Link tabhi bhejo jab samne wala kholne ko taiyar ho, warna chhoti window bekaar jaati hai.
3. Deadline ke baad `port_forward_status` se jaancho ki link band hua. Abhi bhi khula ho to `port_forward_stop` se turant band karo aur user ko dono baat batao.
4. User jaldi band karna chahe to `port_forward_stop` (port/name ya all).
5. Sirf ek vyakti ko kuch minute ke liye dikhana ho to file ki copy ya screenshot bhejna behtar hai (koi khula link nahi bachta).

## Dhyan
- App band hone par link toh gir sakta hai; link chalne ke liye phone ko on aur app ko chalta rakhna padta hai. Ye bata do.
- Kisi anjaan anonymous file-host par file mat daalo.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
