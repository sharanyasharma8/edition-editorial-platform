import { afterEach, describe, expect, it, vi } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { AIWorkbench } from "@/components/AIWorkbench";
import type { ComponentProps } from "react";
import type { BrandSlug } from "@/lib/types";

vi.mock("next/link", () => ({
  default: ({ href, children, ...props }: ComponentProps<"a">) => (
    <a href={href} {...props}>{children}</a>
  ),
}));

const props = {
  title: "A considered editorial story",
  dek: "A short deck for a meaningful editorial story.",
  body: "A longer editorial draft used to test the consent boundary.",
  brand: "edit" as BrandSlug,
};

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("AIWorkbench external-processing consent", () => {
  it("uses consent for one package request only", async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({
        mode: "demo",
        label: "DEMO",
        headlineSuggestions: ["First direction", "Second direction", "Third direction"],
        summary: "An editorial summary for the test request.",
        tags: ["Culture", "Ideas", "Design"],
        seoDescription: "A considered SEO description long enough for the component.",
        altText: "A considered description of the visible image details.",
        requiresHumanApproval: true,
      }),
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<AIWorkbench {...props} />);
    const consent = screen.getByRole("checkbox");
    const generate = screen.getByRole("button", { name: /generate story package/i });

    await user.click(consent);
    await user.click(generate);

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(JSON.parse(fetchMock.mock.calls[0][1].body as string).allowExternalProcessing).toBe(true);
    expect(consent).not.toBeChecked();

    await user.click(generate);
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    expect(JSON.parse(fetchMock.mock.calls[1][1].body as string).allowExternalProcessing).toBe(false);
    expect(consent).not.toBeChecked();
  });

  it("uses consent for one streaming request only", async () => {
    const user = userEvent.setup();
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      body: {
        getReader: () => ({
          read: async () => ({ done: true, value: undefined }),
        }),
      },
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<AIWorkbench {...props} />);
    const consent = screen.getByRole("checkbox");
    await user.click(consent);
    await user.click(screen.getByRole("button", { name: /request a writing note/i }));

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(JSON.parse(fetchMock.mock.calls[0][1].body as string).allowExternalProcessing).toBe(true);
    expect(consent).not.toBeChecked();
  });
});
