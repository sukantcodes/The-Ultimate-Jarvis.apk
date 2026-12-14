package com.jarvis.assistant.provider

/**
 * Built-in design and building know-how, added to the system prompt only for requests that need it. It travels with
 * the first request, so any model gets it without spending a tool round.
 */
object CraftLibrary {

    private val web = Regex("(?i)\\b(web ?site|web ?page|web ?app|landing page|portfolio|home ?page|html|frontend|front end|dashboard|3d|three\\.?js)\\b|ওয়েবসাইট|वेबसाइट")
    private val game = Regex("(?i)\\bgames?\\b|গেম|गेम")
    private val three = Regex("(?i)\\b(3d|three\\.?js|webgl|immersive|globe|particles?)\\b")
    private val document = Regex("(?i)\\b(pdf|pptx?|power ?point|presentation|slides?|docx|word (file|document)|excel|xlsx|spreadsheet|report|resume|cv|brochure|invoice)\\b|পিডিএফ|पीडीएफ")

    const val DESIGN_RULES = """
DESIGN RULES (a site must not look AI generated; the user's own wishes override them):
1. Pick one concrete art direction from the subject (for example editorial, brutalist, luxury, retro, technical) and keep to it.
2. No default purple-blue gradient on white or black. Choose 1 background, 1 text, 1 accent colour as CSS variables, taken from the subject.
3. Two characterful fonts from Google Fonts (display and body), not Inter, Roboto or Arial alone. Large type contrast using clamp().
4. Break the template: no centred hero followed by three identical icon cards. Use asymmetry, overlap, varied section layouts.
5. Real, specific copy for this subject. No lorem ipsum, no "Unlock/Elevate/Seamless", no invented statistics, reviews or client logos.
6. No emoji as icons. Use inline SVG icons drawn in one consistent style.
7. Show the subject: canvas, SVG or CSS artwork made for it, never empty grey boxes or broken image links.
8. Motion has a purpose: one signature moment plus quiet reveals and hover states; respect prefers-reduced-motion.
9. Mobile first: works at 360px with no sideways scroll, touch targets 44px, readable contrast, visible focus.
10. Finish the details: working navigation and buttons, forms with states, a real footer, favicon, page title, no console errors."""

    private const val MOTION = """
READY ELEMENTS (adapt colours and sizes to the art direction):
- Reveal on scroll: const io=new IntersectionObserver(es=>es.forEach(e=>e.isIntersecting&&(e.target.classList.add('in'),io.unobserve(e.target))),{threshold:.15});document.querySelectorAll('.rv').forEach(n=>io.observe(n)); CSS .rv{opacity:0;transform:translateY(28px);transition:.7s cubic-bezier(.2,.7,.2,1)}.rv.in{opacity:1;transform:none}
- 3D tilt card: el.onpointermove=e=>{const r=el.getBoundingClientRect(),x=(e.clientX-r.left)/r.width-.5,y=(e.clientY-r.top)/r.height-.5;el.style.transform=`perspective(800px) rotateY(${'$'}{x*10}deg) rotateX(${'$'}{-y*10}deg)`};el.onpointerleave=()=>el.style.transform='';
- Kinetic marquee: duplicate the row, animate transform translateX(0 to -50%) linear infinite.
- Scroll-linked effects: GSAP with ScrollTrigger from https://cdn.jsdelivr.net/npm/gsap@3.12.5/dist/gsap.min.js and .../ScrollTrigger.min.js
- Smooth scrolling: https://cdn.jsdelivr.net/npm/lenis@1.1.13/dist/lenis.min.js ; const l=new Lenis();(function f(t){l.raf(t);requestAnimationFrame(f)})(0)
- Text stagger: wrap each word in a span and set transition-delay by index."""

    private const val THREE = """
3D SCENE (three.js, inside <script type="module">):
import * as THREE from 'https://cdn.jsdelivr.net/npm/three@0.160.0/build/three.module.js';
const c=document.querySelector('#scene'),r=new THREE.WebGLRenderer({canvas:c,antialias:true,alpha:true});r.setPixelRatio(Math.min(devicePixelRatio,2));
const s=new THREE.Scene(),cam=new THREE.PerspectiveCamera(45,1,.1,100);cam.position.z=6;
s.add(new THREE.HemisphereLight(0xffffff,0x222233,1.4));const k=new THREE.DirectionalLight(0xffffff,2);k.position.set(3,4,5);s.add(k);
const mesh=new THREE.Mesh(new THREE.TorusKnotGeometry(1.3,.38,180,32),new THREE.MeshStandardMaterial({metalness:.6,roughness:.25}));s.add(mesh);
function size(){const w=c.clientWidth,h=c.clientHeight;r.setSize(w,h,false);cam.aspect=w/h;cam.updateProjectionMatrix()}addEventListener('resize',size);size();
r.setAnimationLoop(t=>{mesh.rotation.set(t*.0002,t*.0003,0);r.render(s,cam)});
Shape the geometry, materials and particles (THREE.Points) around the subject; give the canvas a CSS size and a fallback background."""

    private const val GAME = """
GAME RULES: one self-contained index.html on a canvas. requestAnimationFrame loop with delta time capped at 0.033 s; canvas scaled by devicePixelRatio;
touch controls (pointer events, touch-action:none) as well as keyboard; start, pause, game-over and restart screens; score and best score
(localStorage inside try/catch); particles, screen shake and WebAudio sound effects for feedback; difficulty that rises gradually."""

    private const val DOCUMENTS = """
DOCUMENT CRAFT: deliver a finished, professional file on the first try with create_document. Plan the structure for the reader, then write full real
content: '# Title', a '> one-line subtitle', ## sections with short paragraphs, bullets, a markdown table wherever things are compared, and a closing
next-steps section. Slides: cover, agenda, one idea per slide, at most 6 bullets of under 12 words, separated by '---'. Spreadsheets: a clear header row, one fact per cell.
Pick a look with a first line 'theme: <name>' (midnight, emerald, sunset, ocean, plum, graphite, crimson) that suits the subject, and vary it between files.
Pictures: ![caption](image: precise search words) on its own line (2-5 in a long document or deck). Slides: bullets written 'value | label' become big number cards,
2-4 short bullets become feature cards, a slide with a picture gets a split layout. Spreadsheets: start another sheet with a line '=== Sheet name', use real formulas
such as =B2*C2, and a Status column (Done, Pending, Overdue) gets colour coded.
Spreadsheets also get an Overview sheet with total cards and charts built for them; keep header names crisp (1-3 words), write amounts with currency symbols (₹1,200 or $45.50), dates as 2026-12-05, percentages as 18.5%, and real Excel formulas (=B2*C2, =SUM(D2:D9)) so every sheet renders print-ready with zero overlapping text.
PRESENTATIONS: for PowerPoint/slides, write every slide yourself and pass it as 'content' to create_presentation (open_studio=false), or to create_document with a .pptx path. The app designs and animates it.
CHANGES: when the user asks to change, fix, improve or add something in a file that already exists, NEVER create it again. Call read_document (it shows the exact source text), then
edit_document with only the pieces that change; the file keeps its name and look. When asked to find or fix mistakes, call review_document, fix every listed problem in one
edit_document call, and call review_document again until it reports 0 problems. If the user attached data (a photo, PDF or file), build the document from that data exactly; never invent rows.
Never invent figures, quotes or sources; if a number is an assumption, label it. Write in the user's language."""

    private val pdf = Regex("(?i)\\b(pdf|assignment|project (report|file)|report|brochure|study notes|certificate|resume|cv|proposal|itinerary)\\b|পিডিএফ|पीडीएफ")

    /** Points the model at the PDF intelligence tool; the older format below stays for models that cannot call it. */
    const val PDF_STYLED_NOTE = "PDF RULE: every PDF is made with the create_styled_pdf tool, never with create_document or write_file. Pass the user's request in their words (and source_path for an uploaded file). Do not ask which style: the app reads the request, picks the design that fits its subject and purpose, and varies it from the user's recent PDFs."

    /** The whole PDF format with one worked example, so a small model can copy the shape and a large one can vary it. */
    const val PDF_DESIGN = """
PREMIUM PDF: the app draws the cover, frames, headings, tables, photo plates, contents page and page numbers. You only write the text below, so never write HTML, CSS or a script.
Shape (copy it, replace every word with the real subject, drop any line you have no real content for):
design: heritage
badge: College English Project • 2026-2027
# Main Title
> One-line subtitle
![](image: wide photo of the subject)
strip: Key fact • Key fact • Key fact
motto: "A short real quotation" | Who said it
[DETAILS Student & Submission Details]
Student Name:
Roll Number:

## 1. First Section
Two to four full paragraphs with **key terms** in bold.
> **Key Summary** The one thing to remember.

## 2. Second Section
| Year | Event | Why it matters |
|---|---|---|
| 1901 | ... | ... |

[PHOTOS Heading for these pictures]
![Name of place | One line about it](image: precise search words)
![Name of place | One line about it](image: precise search words)

[FINALE Closing Picture]
![Closing title | Closing sentence](image: wide scenic photo)

## Sources
1. [Site name](https://real-address-you-actually-used)

DESIGNS, choose by subject or by what the user asks and vary between files: heritage, academic, elegant (framed); executive, vibrant (title band); modern, corporate (side bar);
royal, noir (dark and gold); magazine, minimal (editorial); aurora, blueprint (geometric); nature, voyage (full photo cover); coral (colour block).
BLOCKS: '[CUTOUTS Heading]' makes large print-and-paste pictures with dashed edges, two per page. '[CHART Title]' then 'label: number' lines makes a bar chart. '[PAGEBREAK]' starts a page.
'contents: off' or 'cover: off' removes those pages; a letter, resume or one-page note should use 'cover: off'. An empty value in [DETAILS] prints a blank line to write on; never invent a name or roll number.
PICTURES: 'image:' finds real photos (use it for real places and people); 'ai:' draws an illustration, and then say in the text that it is an illustration. At most 16.
QUALITY: real, specific, complete writing; each section earns its heading; cite only sources you actually have; no placeholder text. Write in the user's language."""

    private const val SPEED = """
BUILD FAST: decide the design silently, then write each file complete in a single tool call (append_file only if it will not fit). A website is a folder with index.html,
styles.css and script.js; a small game may be one index.html. Install nothing. Do not re-read a file that was written successfully.
Start the preview once, then answer in a few lines naming the files. Do not paste file contents into the reply."""

    private val slides = Regex("(?i)\\b(pptx?|power ?point|presentation|slides?|slide ?show|pitch deck)\\b|পাওয়ারপয়েন্ট|প্রেজেন্টেশন|प्रेजेंटेशन|पावरपॉइंट")

    /** The whole slide format with one worked example, concise for any model size. */
    const val SLIDE_DESIGN = """
PREMIUM SLIDES: the app draws every design, colour palette, 3D visual, transition and animation. You only write the text below; never write HTML, XML or scripts, and never invent figures.
Shape (copy it, replace every word with real facts for the subject):
design: auto
motion: cinematic
palette: auto
Main Title
One-line subtitle
Presented by ...
![](image: wide photo of the subject)
---
Agenda
[AGENDA]
---
First Part
[SECTION]
One line saying what this part answers
[3D globe]
---
A Clear Claim As The Title
Short point with one **key term**
Short point
Short point
![Caption](image: precise search words)
> The one thing to remember
Notes: What the speaker says here, in full sentences.
---
How It Developed
[TIMELINE]
Year | What happened
Year | What happened
---
Two Choices Compared
[COMPARE]
## First choice
Point
## Second choice
Point
---
The Details
| Item | Role | Why |
|---|---|---|
| ... | ... | ... |
---
Thank You
Questions are welcome

OPTIONS (keep them simple — unknown values fall back cleanly):
- design: 'auto' (picks by topic and avoids repeating recent decks), or a style/family such as luxury, glass, neon, editorial, isometric, aurora, swiss, retro, nature, tech, academic, indian heritage, noir, modern, royal, blueprint, voyage, coral.
- motion: calm, cinematic, dynamic, minimal, or no animation.
- palette: optional colours such as 'blue and gold' or 'teal and obsidian' (auto-contrasted).
- tags: [AGENDA] [SECTION] [TIMELINE] [COMPARE] [STEPS] [QUOTE] [FULL] [CHART name] (only real/labelled numbers) [3D globe|cubes|rings|spheres|ribbons|particles|podiums] [CLOSING].
- story: 8-12 slides unless asked otherwise; mix 4+ layouts; <=6 short bullets (<12 words) per slide; detail goes in Notes. Write in the user's language."""

    /** The extra instructions for [request], or an empty string when it is not a creation request. */
    fun forRequest(request: String): String {
        val isGame = game.containsMatchIn(request)
        val isWeb = web.containsMatchIn(request)
        val isSlides = slides.containsMatchIn(request)
        val isDocument = isSlides || document.containsMatchIn(request) || pdf.containsMatchIn(request)
        if (!isGame && !isWeb && !isDocument) return ""
        val parts = ArrayList<String>()
        if (isWeb || isGame) parts += DESIGN_RULES
        if (isWeb) parts += MOTION
        if (three.containsMatchIn(request)) parts += THREE
        if (isGame) parts += GAME
        if (isDocument) parts += DOCUMENTS
        if (pdf.containsMatchIn(request)) parts += PDF_DESIGN
        if (pdf.containsMatchIn(request)) parts += PDF_STYLED_NOTE
        if (isSlides) parts += SLIDE_DESIGN
        parts += SPEED
        return "\n\n" + parts.joinToString("\n") { it.trim() }
    }
}
