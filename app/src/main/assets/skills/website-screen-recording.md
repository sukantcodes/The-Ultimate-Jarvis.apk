---
name: website-screen-recording
description: Website ka demo dikhane ke liye script, scroll/tap ka flow aur screenshots; video ki honest limits ke saath
---
# Website Demo Capture
Jab user kisi website ka demo video ya feature-by-feature walkthrough chahe.

## Steps
1. Pehle tay karo recording kya sabit kare. Features ko us order me likho jisme dekhne wala mile (hero, search, ek item, editor, closing) aur har ek ke liye scroll/tap likho.
2. Frame wahi rakho jahan dekhi jayegi: phone/reel ke liye vertical (1080x1920), desktop ke liye landscape (1920x1080).
3. Page `browser_open` se kholo, `browser_action` (scroll, click, type) se script ke hisaab se chalao, har state ke baad `browser_screenshot`. Typing dheere, har tap ke baad rukawat.
4. Asli screen VIDEO banane ka apna tool abhi nahi hai. Saaf bolo; user phone ka built-in screen recorder chalaye aur main page ko step-by-step chalaun, ya main numbered screenshots ka set deta hoon. Page-capture ko "highest quality screen recording" mat bolo.
5. Native dialog (colour picker, file chooser) se bacho, wo flow rok dete hain.
6. Screenshots `create_archive` ya `deliver_file` se do; kitne mile aur kaunse feature dikhe, wo sach batao.

## Mat karna
- Jo quality/frame rate sach me mapi nahi, uska daava mat karo.
- Voiceover ya music tabhi jab user maange.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
