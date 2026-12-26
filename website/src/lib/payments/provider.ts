import type { CurrencyCode } from "@/lib/pricing";

export interface CheckoutInput {
  orderId: string;
  userId: string;
  email: string;
  planCode: "pro";
  interval: "month" | "year";
  durationDays: number;
  amountMinor: number;
  currency: CurrencyCode;
  returnUrl: string;
}

export interface CheckoutSessionResult {
  providerCode: string;
  providerOrderId: string | null;
  checkoutUrl: string | null;
  status: "pending" | "awaiting_verification" | "ready_for_gateway";
  message: string;
}

export interface VerifiedPaymentEvent {
  valid: boolean;
  externalEventId: string;
  eventType: "payment.paid" | "payment.failed" | "payment.refunded" | "ignored";
  orderId?: string;
  providerPaymentId?: string;
  payload: Record<string, unknown>;
}

/**
 * Gateway-agnostic payment provider contract.
 * Plug in any free gateway at Phase 5 by implementing this interface and registering it below.
 */
export interface PaymentProvider {
  readonly code: string;
  readonly isLive: boolean;
  createCheckout(input: CheckoutInput): Promise<CheckoutSessionResult>;
  verifyWebhook(req: Request, rawBody: string, secret: string): Promise<VerifiedPaymentEvent>;
}

/**
 * Safe placeholder used until the owner plugs in their chosen free payment gateway in Phase 5.
 * Never fakes a payment success or unlocks Pro automatically.
 */
export class PendingFreeGatewayProvider implements PaymentProvider {
  readonly code = "pending_free_gateway";
  readonly isLive = false;

  async createCheckout(input: CheckoutInput): Promise<CheckoutSessionResult> {
    return {
      providerCode: this.code,
      providerOrderId: `pending_${input.orderId}`,
      checkoutUrl: null,
      status: "awaiting_verification",
      message:
        "Online payment gateway is being connected. Your order has been saved honestly with no charge — activate instantly with a Pro Activation Key from the owner or start your 7-day free trial.",
    };
  }

  async verifyWebhook(): Promise<VerifiedPaymentEvent> {
    return {
      valid: false,
      externalEventId: "",
      eventType: "ignored",
      payload: {},
    };
  }
}

const providers: Record<string, PaymentProvider> = {
  pending_free_gateway: new PendingFreeGatewayProvider(),
};

export function getPaymentProvider(code?: string): PaymentProvider {
  const key = (code || process.env.ACTIVE_PAYMENT_PROVIDER || "pending_free_gateway").trim();
  return providers[key] ?? providers.pending_free_gateway;
}

export function listRegisteredProviders(): Array<{ code: string; isLive: boolean }> {
  return Object.values(providers).map((p) => ({ code: p.code, isLive: p.isLive }));
}
