---
name: file-hosting
description: File ko link/share se pahunchana. Google Drive app me ho to google-drive-manager, WhatsApp photo ho to photo-share
---
# File Sharing
Jab user ek file kisi ko dena ya link se share karna chahe.

## Steps
1. Pehle samjho: kisko chahiye, kitne samay ke liye, edit karenge ya sirf dekhenge. Sirf user ko chahiye to `deliver_file` ka download card kaafi hai.
2. WhatsApp par bhejni ho to `uf_prepare_whatsapp_share` se file taiyar karo, phir `send_whatsapp_message` ya share ka flow.
3. Phone par chalti website/app ka link chahiye to `preview_start` + `port_forward_start` (minutes ke saath); samay ki haddein timed-public-link-expiry me.
4. Kai file ek saath: `create_archive` se ek zip, `inspect_archive` se check, phir do.
5. Lambe samay ya khaas logon tak: user ka apna storage (google-drive-manager skill) ya GitHub (`github_put_file` / release) jahan user ne kaha ho.
6. Kabhi bhi anjaan anonymous file-hosts (jaise catbox, transfer.sh) khud mat chuno. Ek se mana ho to doosra mat azmao.
7. Sensitive file (ID, report, paisa) ko khule link par mat daalo. Aise me user ka tay kiya hua surakshit raasta, aur pehle batao.

## Check
- Link ya card khul raha hai ye dekho, tab "ho gaya" bolo. Link ka expiry/access saaf batao.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
