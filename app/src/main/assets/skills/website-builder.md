---
name: website-builder
description: User website, landing page, portfolio, store ya kisi bhi business ki site banwana chahe to poori deployable site banana
---
# Website Builder

Jab user bole "website bana do", "landing page chahiye", "meri shop ki site", "portfolio banao" ya kisi business ke liye site maange, ye routine chalao.

## Steps
1. Request se samjho: business ka naam, kis cheez ki site hai, kaun dekhega, kya style chahiye (luxury, minimal, colorful, futuristic, 3D, corporate). Jo nahi bataya wo khud sensible choose karo, user se baar baar mat poochho.
2. Direction pakka na ho to `website_design_families` call karo (category ke saath) aur jo family fit ho uske keywords `style` me use karo.
3. `website_generate` call karo:
   - `name`: chhota folder naam, jaise `atelier-nova`
   - `prompt`: site kis liye hai, 1-2 line
   - `category`: jo fit ho (ecommerce, portfolio, agency, saas, restaurant, real_estate, education, automotive, photography, technology, consulting, product_launch...)
   - `style`: comma se keywords
   - `features`: zaroorat ho to three_d, ecommerce, filtering
   - `spec_json`: apna content JSON me do: businessName, headline, description, primaryCallToAction, contentHighlights (4-6 real points), styleKeywords. Generic lines mat likho, business ke hisaab se likho.
   - Same brief pe naya design chahiye to `seed` badlo.
4. Result me jo score aur gate aaye wahi user ko batao. Gate FAILED ho to critical defect seedha batao, chhupao mat.
5. User dekhna chahe to `preview_start` (usi name ke saath). Ye address sirf isi phone pe chalta hai, ye clearly bolo.
6. Download ya host karna ho to `project_export` se ZIP do.
7. Doubt ho ya user edit ke baad check karna chahe to `website_inspect` chalao aur report ka summary do.

## User ko kya batana hai
- 3-5 line: site ka naam, design family, quality score /100, gate pass ya fail, aur agla step (preview ya ZIP).
- Contact form browser me validate hota hai aur status dikhata hai, lekin kahin bhejta nahi jab tak backend connect na ho. Ye ek line me zaroor batao.
- Checkout, login ya database ho to bolo ye integration boundary hai, asli payment ya login abhi live nahi hai.

## Mat karna
- Score ya pass/fail khud se mat banao, sirf tool result wala batao.
- Asli payment, login ya form submission chal raha hai ye kabhi mat bolo.
- Preview link ko public link mat batao.
- Pehle se bana project bina poochhe overwrite mat karo; user haan bole tabhi `overwrite` true karo.
