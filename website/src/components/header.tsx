"use client";

import Link from "next/link";
import { Menu, X } from "lucide-react";
import { useEffect, useState } from "react";
import { primaryNav } from "@/lib/site";

export function Header() {
  const [open, setOpen] = useState(false);
  const [scrolled, setScrolled] = useState(false);
  useEffect(() => {
    const update = () => setScrolled(window.scrollY > 24);
    update();
    window.addEventListener("scroll", update, { passive: true });
    return () => window.removeEventListener("scroll", update);
  }, []);
  return (
    <header className={`site-header ${scrolled ? "scrolled" : ""}`}>
      <nav className="nav shell" aria-label="Primary navigation">
        <Link className="brand" href="/" onClick={() => setOpen(false)}><span className="brand-mark" aria-hidden="true" />JARVIS</Link>
        <div className={`nav-links ${open ? "open" : ""}`}>
          {primaryNav.map((item) => <Link href={item.href} key={item.href} onClick={() => setOpen(false)}>{item.label}</Link>)}
          <Link className="button button-primary" href="/download" onClick={() => setOpen(false)}>Download</Link>
        </div>
        <button className="menu-button" type="button" aria-label={open ? "Close navigation" : "Open navigation"} aria-expanded={open} onClick={() => setOpen(!open)}>{open ? <X size={19} /> : <Menu size={19} />}</button>
      </nav>
    </header>
  );
}
