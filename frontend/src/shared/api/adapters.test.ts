import { describe, expect, it, vi } from "vitest";
import {
  AuditApiAdapter,
  AuthApiAdapter,
  AxiosHttpClientAdapter,
  CommentsApiAdapter,
  FilesApiAdapter,
  NotificationsApiAdapter,
  RequestsApiAdapter,
  UsersApiAdapter,
} from "./adapters";

function createMockHttp() {
  return {
    get: vi.fn(),
    post: vi.fn(),
    patch: vi.fn(),
  };
}

describe("API Adapters", () => {
  it("AxiosHttpClientAdapter unwraps response.data for get, post, patch", async () => {
    const axiosLike = {
      get: vi.fn().mockResolvedValue({ data: { ok: true } }),
      post: vi.fn().mockResolvedValue({ data: { id: "1" } }),
      patch: vi.fn().mockResolvedValue({ data: { updated: true } }),
    };
    const adapter = new AxiosHttpClientAdapter(axiosLike);

    await expect(adapter.get("/health")).resolves.toEqual({ ok: true });
    await expect(adapter.post("/items", { name: "x" })).resolves.toEqual({ id: "1" });
    await expect(adapter.patch("/items/1", { name: "y" })).resolves.toEqual({ updated: true });
  });

  it("AuthApiAdapter calls expected auth endpoints including logout and propagates errors", async () => {
    const http = createMockHttp();
    const auth = new AuthApiAdapter(http);
    const demoUser = { id: "u1", email: "a@b.c", full_name: "Test", role: "client" };
    http.post.mockResolvedValueOnce({ user: demoUser });
    http.get.mockRejectedValueOnce(new Error("401"));

    await expect(auth.login({ email: "a@b.c", password: "123" })).resolves.toEqual({
      user: demoUser,
    });
    expect(http.post).toHaveBeenCalledWith("/auth/login", { email: "a@b.c", password: "123" });

    http.post.mockResolvedValueOnce({ user: demoUser });
    await expect(
      auth.register({ email: "b@b.c", password: "123", full_name: "Test" })
    ).resolves.toEqual({ user: demoUser });
    expect(http.post).toHaveBeenCalledWith("/auth/register", {
      email: "b@b.c",
      password: "123",
      full_name: "Test",
    });

    http.post.mockResolvedValueOnce(undefined);
    await expect(auth.logout()).resolves.toBeUndefined();
    expect(http.post).toHaveBeenCalledWith("/auth/logout");

    http.post.mockResolvedValueOnce(undefined);
    await expect(
      auth.changePassword({
        current_password: "OldPassword1!",
        new_password: "NewPassword2!",
      })
    ).resolves.toBeUndefined();
    expect(http.post).toHaveBeenCalledWith("/auth/change-password", {
      current_password: "OldPassword1!",
      new_password: "NewPassword2!",
    });

    await expect(auth.getMe()).rejects.toThrow("401");
  });

  it("RequestsApiAdapter, CommentsApiAdapter, FilesApiAdapter, Audit, Users, Notifications route properly", async () => {
    const http = createMockHttp();
    http.get.mockResolvedValue([]);
    http.post.mockResolvedValue({});
    http.patch.mockResolvedValue({});

    const controller = new AbortController();
    const requests = new RequestsApiAdapter(http);
    await requests.getAll({ page: 1 }, controller.signal);
    expect(http.get).toHaveBeenCalledWith("/requests", {
      params: { page: 1 },
      signal: controller.signal,
    });
    await requests.getById("r1");
    await requests.create({ description: "test" }, "idem-key-1");
    expect(http.post).toHaveBeenCalledWith(
      "/requests",
      { description: "test" },
      { headers: { "Idempotency-Key": "idem-key-1" } }
    );
    await requests.getReport({ from: "2026-01-01", to: "2026-01-31" });
    await requests.getWorkload();
    expect(http.get).toHaveBeenCalledWith("/requests/workload");
    await requests.update("r1", { internal_notes: "note", version: 2 });
    await requests.updateStatus("r1", { status: "paused", comment: "wait", version: 2 });
    await requests.assign("r1", "t1", 3);
    await requests.getStats({ filter_type: "client" });

    expect(http.post).toHaveBeenCalledWith("/requests/r1/assign", {
      technician_id: "t1",
      version: 3,
    });

    const comments = new CommentsApiAdapter(http);
    await comments.getAll("r1");
    await comments.create("r1", { body: "hi", is_internal: true });
    expect(http.post).toHaveBeenCalledWith("/requests/r1/comments", {
      request_id: "r1",
      body: "hi",
      is_internal: true,
    });

    const files = new FilesApiAdapter(http);
    const file = new File(["img"], "photo.png", { type: "image/png" });
    await files.upload("r1", file);
    await files.getAll("r1");
    await files.download("/requests/r1/attachments/a1/download", controller.signal);
    expect(http.get).toHaveBeenCalledWith("/requests/r1/attachments/a1/download", {
      responseType: "blob",
      signal: controller.signal,
    });
    expect(http.post).toHaveBeenCalledWith("/requests/r1/upload", expect.any(FormData));

    const audit = new AuditApiAdapter(http);
    await audit.getLogs("r1");

    const users = new UsersApiAdapter(http);
    await users.getAll();
    await users.getTechnicians();
    await users.create({
      email: "tech@test.com",
      password: "secret",
      full_name: "Техник",
      role: "technician",
    });
    await users.update("u1", { is_active: false, role: "client", version: 2 });
    await users.resetPassword("u1", { new_password: "NewPassword2!" });
    await users.getAuditLogs(25);
    expect(http.post).toHaveBeenCalledWith("/users", {
      email: "tech@test.com",
      password: "secret",
      full_name: "Техник",
      role: "technician",
    });
    expect(http.patch).toHaveBeenCalledWith("/users/u1", {
      is_active: false,
      role: "client",
      version: 2,
    });
    expect(http.post).toHaveBeenCalledWith("/users/u1/reset-password", {
      new_password: "NewPassword2!",
    });
    expect(http.get).toHaveBeenCalledWith("/users/audit", { params: { limit: 25 } });

    const notifications = new NotificationsApiAdapter(http);
    await notifications.getAll(controller.signal);
    await notifications.getUnreadCount(controller.signal);
    expect(http.get).toHaveBeenCalledWith("/notifications", { signal: controller.signal });
    expect(http.get).toHaveBeenCalledWith("/notifications/unread-count", {
      signal: controller.signal,
    });
    await notifications.markRead("n1");
    await notifications.markAllRead();

    expect(http.post).toHaveBeenCalledWith("/notifications/read-all");
  });
});
