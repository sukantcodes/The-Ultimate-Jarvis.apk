---
name: reference-app-recreation
description: Kisi maujooda app/site jaisa apna version banana, pehle asli flow ka saboot. Seedhi site banani ho to website-builder
---
# Recreate a Reference App
Jab user kisi app/site ki tarah ka banwana chahe ("is jaisa bana do").

## Steps
1. Pakka karo kaun sa target. Do-teen milte-julte hon to naam leke ek chhota sawal; sirf usi me banao. Kaun si layer match karni hai: features, screen flow, design ya motion.
2. Saboot lo: user ki screen recording/screenshots, ya public site ko `browser_open` + `browser_screenshot` + `browser_inspect` se. Login/upload ke peeche ki screen khud nahi dekh sakte to user se recording maango; APK sirf features/permissions ka saboot hai, screen order ka nahi.
3. Parity map likho: har screen, controls, defaults, empty states, aur har cheez "dekhi / andaaza / pata nahi" me. Pata nahi wale hisse ko andaze se mat bharo, poochho ya flag karo. Reference ke bug (galat ginti, kate label) copy mat karo.
4. Pehle ek poora main-task path banao: `website_generate` (web) ya project files `create_document`/`write_file`. Sirf wahi design/naam apna rakho jo user ne copy ko nahi kaha. Reference ka code, naam, logo, artwork mat uthao jab tak user ke paas haq na ho.
5. Parity pura hone ke baad hi extras. Extras user ko options ki tarah do, apni marzi se mat jodo.
6. Check: matched / gaps / untested ki saaf list. Browser me chalna phone par chalne ka saboot nahi hai: user ka phone-test hi aakhri sach.

## Keys aur free-quota
- Provider ki key kabhi front-end code ya chat me nahi; server side secret me.
- Ek service ke kai account banakar free quota mat badhao.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
