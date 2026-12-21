---
name: customer-outreach
description: Sirf sahmat grahakon ko email/WhatsApp/newsletter likhna aur reply/result napna; spam se bachna
---
# Customer Outreach
Jab user apne customers/subscribers ko offer, update ya follow-up bhejna chahe.

## Steps
1. Pehle pakka karo ki list me log sahmat hain (unhone khud number/email diya aur sandesh lene ko maana). Kharide hue ya anjaan list par kabhi nahi.
2. Maqsad, kaun sa segment, ek hi saaf call-to-action. Message chhota, asli kaam ki baat, aur "band karne" ka tareeka (jaise "STOP likho").
3. Draft: mail ke liye `create_gmail_draft`; WhatsApp/SMS ke liye text. Pehle 1 ko test, phir 5-10, phir chhote batch. 100 se zyada ek saath kabhi nahi.
4. Bhejna user ke kehne par, kam se kam gap rakh kar: `send_whatsapp_message` ek-ek ya Gmail me user ke dwara. WhatsApp par mass message se account ban ho sakta hai; limit ya error aaye to turant ruk jao.
5. Har batch ke baad ginti: kitne gaye, kitne fail. Jinhone "stop" kaha unko list se hatao aur dobara mat bhejo.
6. Result: kitne jawab aaye (`recall_activity`, `search_gmail`); sach batao kya chala, kya nahi.

## Mat karna
- Jhooth/fake urgency, misleading subject, doosre ke naam se bhejna nahi.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
