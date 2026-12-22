---
name: email-management
description: Email ka kaam Gmail tools se (dhoondhna, thread padhna, draft, reply). Gmail app screen chalani ho to gmail-assistant
---
# Email Management
Jab user mail dhoondhna, padhna, triage, draft ya reply karna chahe. (Chhote seedhe Gmail kaam: gmail-assistant bhi.)

## Steps
1. Sahi mailbox: user ka connected Gmail. "Mere inbox me" ka matlab wahi. Account connected na ho to ek line me bolo aur Gmail connect karne ka raasta do; password kabhi mat maango.
2. Dhundo: `search_gmail` (Gmail query jaise `from:bank newer_than:7d is:unread`) se. Phir sahi thread `read_gmail_thread` se poora padho, attachments samet. Sirf subject ya snippet kaafi nahi. User ki khud bheji hui mails bhi us thread me dekho.
3. Poori history manga ho to date limit mat lagao; jo span user ne bola wahi. "Mail nahi mili" kehne se pehle purani, archived aur alag labels dekho. Order/OTP/tracking ke liye us company ki asli transactional mail ko promotional par tarjeeh.
4. Reply: pura thread padho, dekho ki kaam pehle hi ho chuka to nahi. Wahi thread aur wahi account se jawab; recipient ka domain account nahi tay karta.
5. Draft: `create_gmail_draft` (kabhi apne aap send nahi hota). Reply thread par `reply_to_email` (pehle `read_gmail_thread`); ye tabhi bhejta hai jab Gmail ka Autonomous Mode on ho aur user ne is baar saaf "bhej do" kaha ho.
6. Labels/archive/read mark ke liye `modify_gmail_labels`, user ke kehne par.
7. Recipient, subject aur attachment bhejne se pehle ek baar saaf dohrao (voice me ek chhoti line).

## Mat karna
- Naya recipient khud mat jodo. Bulk ya anjaan logon ko mail nahi.
- OTP, password, link ka content bina padhe aage mat bhejo.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
