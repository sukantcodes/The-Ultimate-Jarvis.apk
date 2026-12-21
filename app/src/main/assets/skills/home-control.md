---
name: home-control
description: Ghar ke smart devices (light, fan, plug) aur scenes chalana, aur check karna ki asar hua
---
# Smart Home Control
Jab user ghar ka device on/off karna, kamre ka sab band karna ya scene (movie mode, good night) chalana chahe.

## Steps
1. Device sahi pehchano: kamra, naam, kitna. Naam milte-julte hon to saaf kaho kaun sa; guess mat karo. Pehle `home_list_devices` (filter online/offline) se dekho kaunsa connected hai.
2. Seedha state do: "bedroom light on", toggle nahi (retry me ulta ho jaata hai). `home_control` me user ki baat uske shabdon me (Hindi/Hinglish chalta hai).
3. Scene ke liye `home_run_scene` (sirf wahi jo set hai).
4. Result me success aur verified dono true ho tabhi "ho gaya" bolo. Timeout ya adhoora jawab par pehle `home_list_devices` se state dekho, phir dobara bhejo.
5. Roz ke timed routine ke liye `clock_set_alarm` reminder ya user ko app me automation batao.

## Mat karna
- Camera live-dekhna ya doosre ka camera na karo; sirf jo recorded hai wo, user ke devices tak.
- Aisa device mat chalao jis se suraksha ko khatra ho (jaise gas, geyser lamba) bina user ke saaf kahe.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
