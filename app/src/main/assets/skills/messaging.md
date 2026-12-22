---
name: messaging
description: Kisi ko message bhejna ya chat padhna. WhatsApp me navigate, group, status ho to whatsapp-pro / whatsapp-direct-control
---
# Messaging Other People
Jab user kisi ko message bhejwana ya chat padhwana chahe. (WhatsApp ke detailed control: whatsapp-pro / whatsapp-direct-control.)

## Steps
1. Channel pakdo: user ne jo app/number bola. Message user ke naam se jata hai, isliye wording unki awaaz me, chhota aur saaf.
2. Insaan sahi chuno: naam same ho to number/context dekho; do plausible ho to ek sawaal poochho. Ek-se-ek message maanga ho to kisi group ko mat bhejo, chahe naam milta ho.
3. Bhejne se pehle chat me kya chal raha hai `recall_activity` (query "WhatsApp") se padho, taaki jawab ya poochha hua sawaal dobara na ho.
4. Bhejo: `send_whatsapp_message` (recipient_name, message, confirmed=true). Call ke liye `whatsapp_call` ya `call_contact`.
5. "Bhej diya" tabhi jab tool success de. Dobara bhejna tabhi jab pehla pakka fail ho; warna double message chala jata hai.
6. Baat ko natije tak le jaane ko kaha ho (jaise "ek jawab aane tak dekhte raho") to ye user ko saaf bolo ki jawab padhne ke liye mujhe dobara bulana padega; apne aap nigrani nahi hai.

## Mat karna
- Naya number/naam khud mat gadho. Bulk ya anjaan logon ko mass message nahi.
- OTP, password, card details kisi ko mat bhejo.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
