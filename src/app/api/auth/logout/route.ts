import { NextResponse } from "next/server";
import { clearSession } from "@/lib/auth";
import { isSameOriginRequest } from "@/lib/request-security";

export async function POST(request: Request) {
  if (!isSameOriginRequest(request)) {
    return NextResponse.json({ error: "Cross-origin sign-out is not allowed." }, { status: 403 });
  }
  try {
    await clearSession();
    return NextResponse.json({ ok: true });
  } catch (error) {
    console.error("[edition] Session revocation failed.", error);
    return NextResponse.json(
      { error: "Sign-out could not be confirmed by the session store. Please retry." },
      { status: 503 },
    );
  }
}
