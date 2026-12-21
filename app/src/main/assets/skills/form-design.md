---
name: form-design
description: Form/survey ke sawaal banana aur jawab padhna: saaf sawaal, branching, test; kisi bhi tool me
---
# Form Design
Jab user feedback form, survey, registration ya quiz form banwana chahe.

## Steps
1. Maqsad pakdo: kaun bharega, jawab ka kya karoge, kaunse jawab zaroori hain. Sirf utna poochho jitna kaam ko chahiye.
2. Sawaal likho: ek sawaal = ek baat, neutral shabd. Single choice (ek hi sahi), multiple choice (kai), free text (jab list se kuch chhoot sake). Rating me dono sire label karo, "lagu nahi" option do jahan sach ho.
3. "Zaroori" tabhi jab bina uske kaam nahi chalta. Aasaan sawaal pehle, personal/demographic aakhir me. Pehchaan aur anonymous feedback ko mix mat karo.
4. Banane ka raasta: pura form web page chahiye to `website_generate` ya `create_document` (html) aur `preview_start`; sirf sawaalon ki list chahiye to `create_document` (md/docx). Google Forms/Typeform me user khud login hoga; main sawaal aur options copy-paste layak de sakta hoon.
5. Test: zaroori fields, galat input, branching, adhura jawab. Intro aur thank-you line dekho.
6. Purana form badalna ho to pehle uska structure aur jawab padho; jis sawaal ka matlab wahi hai uska ID/wording na badlo.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
