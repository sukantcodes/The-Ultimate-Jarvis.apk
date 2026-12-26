import { NextResponse } from "next/server";
import { detectCurrencyFromCountry } from "@/lib/pricing";

export const dynamic = "force-dynamic";

export async function GET(req: Request) {
  const country =
    req.headers.get("x-vercel-ip-country") ||
    req.headers.get("cf-ipcountry") ||
    req.headers.get("x-country-code") ||
    "IN";
  const currency = detectCurrencyFromCountry(country);
  return NextResponse.json({ ok: true, country: country.toUpperCase(), currency });
}
