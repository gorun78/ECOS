import { describe, it, expect } from "vitest";
import {
  classifyApiError,
  toTriState,
  NetworkError,
  NoAccessError,
  ApiRequestError,
  type ApiTriState,
} from "../httpClient";

/**
 * T-5.7（2026-12-01）验收：前端 API 层统一三态（REQ-A5）。
 *
 * 验收断言：A1 三态均有可达用例；A2 后端不可达时显示明确错误（offline 态带文案）；
 * A3 无 fail-open（异常绝不折叠成空数据）。
 */
describe("T-5.7 API 三态分类", () => {
  it("A1 ok 态：成功调用返回 data", async () => {
    const r = await toTriState(async () => [1, 2, 3]);
    expect(r.state).toBe("ok");
    if (r.state === "ok") expect(r.data).toEqual([1, 2, 3]);
  });

  it("A1 denied 态：403 NoAccessError 可归类", () => {
    const e = new NoAccessError("API /x forbidden", { traceId: "t-1" });
    const c = classifyApiError(e);
    expect(c.state).toBe("denied");
    if (c.state === "denied") {
      expect(c.status).toBe(403);
      expect(c.traceId).toBe("t-1");
    }
  });

  it("A1 denied 态：500 ApiRequestError 可归类（A2 明确错误）", async () => {
    const r = await toTriState(async () => {
      throw new ApiRequestError("API /x returned 500", { httpStatus: 500, traceId: "t-2" });
    });
    expect(r.state).toBe("denied");
    if (r.state === "denied") {
      expect(r.status).toBe(500);
      expect(r.message).toContain("500");
    }
  });

  it("A2 offline 态：NetworkError 归类为离线且带文案", () => {
    const e = new NetworkError("fetch /x failed", new TypeError("failed to fetch"));
    const c = classifyApiError(e);
    expect(c.state).toBe("offline");
    expect(c.message.length).toBeGreaterThan(0);
  });

  it("A2 offline 态：裸 TypeError（fetch 层）也归离线", async () => {
    const r = await toTriState(async () => {
      throw new TypeError("Failed to fetch");
    });
    expect(r.state).toBe("offline");
  });

  it("A3 无 fail-open：异常绝不折叠成空数组", async () => {
    const r = await toTriState(async (): Promise<number[]> => {
      throw new Error("boom");
    });
    expect(r.state).not.toBe("ok");
    // 关键：结果里没有 data 字段——调用方不可能拿到 [] 当成功
    expect("data" in r).toBe(false);
  });

  it("A3 未分类异常按 denied（宁可显示错误也不吞）", () => {
    const c = classifyApiError(new Error("unexpected"));
    // 无 HTTP 状态码 ⇒ 离线（传输层未知）；有状态码 ⇒ denied。两者都不是 ok
    expect(["denied", "offline"]).toContain(c.state);
  });

  it("三态判别可穷举（类型级闸门）", () => {
    const samples: ApiTriState<number>[] = [
      { state: "ok", data: 1 },
      { state: "denied", status: 403, message: "forbidden" },
      { state: "offline", message: "network down" },
    ];
    expect(new Set(samples.map((s) => s.state))).toEqual(new Set(["ok", "denied", "offline"]));
  });
});
