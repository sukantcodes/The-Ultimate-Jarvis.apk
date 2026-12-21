---
name: original-asset-handover
description: Asli (original) image/animation/avatar assets bina chhede dena, sahi inventory aur honest limits ke saath
---
# Hand Over Original Assets
Jab user "exact", "original", "app wala", "same" asset maange: image, animation, icon, avatar, sticker set.

## Steps
1. Inventory kaam ki asli files se banao, yaad se nahi: `list_files` ya `inspect_archive` se dekho, har set alag gino (light/dark jaise sets me ginti alag hoti hai).
2. Har file ka asli format, size, frame rate aur duration batao: `terminal_run` me ffprobe ho to use; nahi to jo tool se pakka mile wahi. Transparent tabhi kaho jab sach me alpha channel ho.
3. Limits shuru me hi saaf: MP4 me transparency nahi hoti; safed background wali file transparent nahi hai; chhoti original chhoti hi rahegi (upscale se detail nahi aati).
4. Jo mila nahi use naam se likho; andaze se list mat bharo.
5. "Original" ka matlab untouched file: koi remake, recolor, upscale, background hatana nahi. Koi bhi badlaav alag, saaf label wali copy me, original ke saath.
6. Badalna ho to pehle ek sample bhejo, approval ke baad poora set. User "ruk jao" ya "original do" kahe to usi reply me original files do.
7. Poora set manga ho to `create_archive` se ek archive (har theme ka alag folder), `inspect_archive` se check, phir `deliver_file`. Apne app me lagana ho to chhota guide: kaun si file kab, loop ya ek baar, file ke naam wahi.

## Mat karna
- Chhoti ya emoji wali pratikriya = pasand nahi aaya; usi disha me aur mat banao, poochho kya khatakta hai ya reference maango.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
