---
name: image-search
description: Web se asli photo dhoondhna, source aur license ke saath. AI se nayi image banwani ho to chatgpt-image-gen
---
# Image Search
Jab user kisi cheez ki asli photo/wallpaper/reference image dhoondhna ya dikhana chahe. (Naya banana ho to chatgpt-image-gen / `generate_image`.)

## Steps
1. Sawal ko saaf query banao (jagah, cheez, style). Dikhane ke liye `find_images` (query, count); download karke workspace me rakhna ho to `image_search_web` (license_filter ke saath).
2. Pehla result andhadhundh mat lo: wo chuno jo request se sach me milta hai.
3. Har image ke saath uska source page batao (credit/attribution ke liye). License na pata ho to bolo "license pakka nahi".
4. Kisi image ki pehchaan (kaun hai, kahan ki hai) se insaan ko pehchaanna mana hai: sirf wahi batao jo dikh raha hai.
5. Result na mile to query badal kar ek aur baar try karo, phir sach batao.

## Mat karna
- Image ka URL khud gadh kar mat do; sirf tool se mile link.
- Copyrighted/branded characters ki kamaai wale kaam me image mat bhejo; reference ke taur par hi dikhao.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
