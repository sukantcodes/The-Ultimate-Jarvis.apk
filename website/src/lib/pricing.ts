export type CurrencyCode = "INR" | "USD";
export type BillingInterval = "month" | "year";

/** Formats minor currency units (paise/cents) accurately with zero floating-point rounding bugs. */
export function formatPriceMinor(amountMinor: number, currency: CurrencyCode): string {
  const safe = Math.max(0, Math.round(amountMinor));
  const major = safe / 100;
  if (currency === "INR") {
    const showDecimals = safe % 100 !== 0;
    return new Intl.NumberFormat("en-IN", {
      style: "currency",
      currency: "INR",
      minimumFractionDigits: showDecimals ? 2 : 0,
      maximumFractionDigits: 2,
    }).format(major);
  }
  return new Intl.NumberFormat("en-US", {
    style: "currency",
    currency: "USD",
    minimumFractionDigits: safe % 100 === 0 ? 0 : 2,
    maximumFractionDigits: 2,
  }).format(major);
}

export function computeSavingsPercent(monthlyMinor: number, yearlyMinor: number): number {
  const baseline = monthlyMinor * 12;
  if (baseline <= 0 || yearlyMinor >= baseline) return 0;
  return Math.round(((baseline - yearlyMinor) / baseline) * 100);
}

export function detectCurrencyFromCountry(countryHeader: string | null | undefined): CurrencyCode {
  const code = (countryHeader ?? "").trim().toUpperCase();
  if (code === "IN") return "INR";
  return "USD";
}

export interface PromoMathInput {
  subtotalMinor: number;
  interval: BillingInterval;
  currency: CurrencyCode;
  grantType: "percent_off" | "fixed_off" | "free_days";
  discountValue: number;
  promoCurrency: string | null;
  stackableWithYearly: boolean;
}

export function applyPromoDiscount(input: PromoMathInput): {
  discountMinor: number;
  totalMinor: number;
  freeDays: number;
  allowed: boolean;
  reason?: string;
} {
  if (input.grantType === "free_days") {
    return {
      discountMinor: 0,
      totalMinor: input.subtotalMinor,
      freeDays: Math.max(1, Math.min(3650, Math.floor(input.discountValue))),
      allowed: true,
    };
  }
  if (input.interval === "year" && !input.stackableWithYearly) {
    return {
      discountMinor: 0,
      totalMinor: input.subtotalMinor,
      freeDays: 0,
      allowed: false,
      reason: "This promo code cannot be combined with the yearly discount.",
    };
  }
  if (input.promoCurrency && input.promoCurrency !== input.currency) {
    return {
      discountMinor: 0,
      totalMinor: input.subtotalMinor,
      freeDays: 0,
      allowed: false,
      reason: `This promo code applies to ${input.promoCurrency} orders only.`,
    };
  }
  let discount = 0;
  if (input.grantType === "percent_off") {
    const pct = Math.max(1, Math.min(100, input.discountValue));
    discount = Math.floor((input.subtotalMinor * pct) / 100);
  } else {
    discount = Math.min(input.subtotalMinor, Math.max(0, Math.floor(input.discountValue)));
  }
  return {
    discountMinor: discount,
    totalMinor: Math.max(0, input.subtotalMinor - discount),
    freeDays: 0,
    allowed: true,
  };
}
