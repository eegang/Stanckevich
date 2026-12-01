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

  it("AuthApiAdapter calls expected auth endpoints and propagates errors", async () => {
    const http = createMockHttp();
    const auth = new AuthApiAdapter(http);
    http.post.mockResolvedValueOnce({ token: "jwt" });
    http.get.mockRejectedValueOnce(new Error("401"));

    await expect(auth.login({ email: "a@b.c", password: "123" })).resolves.toEqual({
      token: "jwt",
    });
    expect(http.post).toHaveBeenCalledWith("/auth/login", { email: "a@b.c", password: "123" });

    await expect(auth.getMe()).rejects.toThrow("401");
  });

  it("RequestsApiAdapter, CommentsApiAdapter, FilesApiAdapter, Audit, Users, Notifications route properly", async () => {
    const http = createMockHttp();
    http.get.mockResolvedValue([]);
    http.post.mockResolvedValue({});
    http.patch.mockResolvedValue({});

    const requests = new RequestsApiAdapter(http);
    await requests.getAll({ page: 1 });
    await requests.getById("r1");
    await requests.create({ description: "test" });
    await requests.update("r1", { internal_notes: "note" });
    await requests.updateStatus("r1", { status: "paused", comment: "wait" });
    await requests.assign("r1", "t1");
    await requests.getStats({ filter_type: "client" });

    expect(http.post).toHaveBeenCalledWith("/requests/r1/assign", { technician_id: "t1" });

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
    expect(http.post).toHaveBeenCalledWith(
      "/requests/r1/upload",
      expect.any(FormData),
      expect.objectContaining({ headers: { "Content-Type": "multipart/form-data" } })
    );

    const audit = new AuditApiAdapter(http);
    await audit.getLogs("r1");

    const users = new UsersApiAdapter(http);
    await users.getAll();
    await users.getTechnicians();

    const notifications = new NotificationsApiAdapter(http);
    await notifications.getAll();
    await notifications.getUnreadCount();
    await notifications.markRead("n1");
    await notifications.markAllRead();

    expect(http.post).toHaveBeenCalledWith("/notifications/read-all");
  });
});
