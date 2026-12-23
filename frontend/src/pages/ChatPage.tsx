import { useEffect, useRef, useState } from "react";
import { apiFetch } from "../api/client";

interface AgentMessage {
  id: number;
  channel: string;
  sender: string;
  content: string;
  createdAt: string;
}

interface TelegramStatus {
  enabled: boolean;
  mode: string;
  botConfigured: boolean;
  chatIdConfigured: boolean;
  maskedChatId?: string | null;
  linkedChatsCount: number;
  connected: boolean;
}

interface OtpResponse {
  otp: string;
  command: string;
  expiresAt: string;
}

export function ChatPage() {
  const [messages, setMessages] = useState<AgentMessage[]>([]);
  const [tgStatus, setTgStatus] = useState<TelegramStatus | null>(null);
  const [otp, setOtp] = useState<OtpResponse | null>(null);
  const [showTgGuide, setShowTgGuide] = useState(false);
  const [input, setInput] = useState("");
  const [sending, setSending] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const bottomRef = useRef<HTMLDivElement | null>(null);

  const load = async () => {
    try {
      const [msgs, status] = await Promise.all([
        apiFetch<AgentMessage[]>("/api/admin/chat/messages?limit=80"),
        apiFetch<TelegramStatus>("/api/admin/chat/telegram-status")
      ]);
      setMessages(msgs);
      setTgStatus(status);
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  };

  useEffect(() => {
    void load();
  }, []);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: "smooth" });
  }, [messages.length]);

  const sendText = async (text: string) => {
    const trimmed = text.trim();
    if (!trimmed || sending) return;
    setErr(null);
    setSending(true);
    try {
      const res = await apiFetch<{ userMessage: AgentMessage; agentMessage: AgentMessage }>(
        "/api/admin/chat/send",
        { method: "POST", body: JSON.stringify({ message: trimmed }) }
      );
      setMessages((prev) => [...prev, res.userMessage, res.agentMessage]);
      setInput("");
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : String(e));
    } finally {
      setSending(false);
    }
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    void sendText(input);
  };

  const generateOtp = async () => {
    setErr(null);
    try {
      const res = await apiFetch<OtpResponse>("/api/admin/chat/telegram-otp", { method: "POST" });
      setOtp(res);
      setShowTgGuide(true);
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  };

  return (
    <div>
      <div className="between" style={{ marginBottom: 14 }}>
        <h1 style={{ margin: 0 }}>Trò chuyện với Trợ lý</h1>
        <div className="row">
          <span className={`badge ${tgStatus?.connected ? "badge-ok" : "badge-warn"}`}>
            Telegram: {tgStatus?.connected ? `Đã kết nối (${tgStatus.maskedChatId || `${tgStatus.linkedChatsCount} tài khoản`})` : "Chưa kết nối"}
          </span>
          <button className="btn btn-sm" onClick={() => setShowTgGuide((v) => !v)}>
            {showTgGuide ? "Ẩn hướng dẫn Telegram" : "Kết nối Telegram"}
          </button>
          <button className="btn btn-sm" onClick={() => void generateOtp()}>
            Tạo mã liên kết OTP
          </button>
        </div>
      </div>

      {err && <div className="alert alert-err">{err}</div>}

      {showTgGuide && (
        <div className="card">
          <h3>Hướng dẫn kết nối Telegram</h3>
          <div className="muted" style={{ lineHeight: 1.7 }}>
            Telegram không cho phép bot tự nhắn theo tên người dùng hay số điện thoại. Để Trợ lý nhắn tin cho bạn:<br />
            1. Mở Telegram, tìm <code>@BotFather</code> → gõ <code>/newbot</code> để tạo bot riêng và sao chép <code>TELEGRAM_BOT_TOKEN</code>.<br />
            2. Điền vào file <code>.env</code> (chạy máy cá nhân) hoặc biến môi trường Render: <code>TELEGRAM_ENABLED=true</code>, <code>TELEGRAM_MODE=polling</code>, <code>TELEGRAM_BOT_TOKEN=&lt;mã_token&gt;</code>.<br />
            3. Mở bot bạn vừa tạo trên Telegram, bấm <b>Bắt đầu (Start)</b> rồi gửi lệnh OTP bên dưới.
          </div>
          {otp && (
            <div className="row" style={{ marginTop: 10 }}>
              <code className="pre" style={{ margin: 0, padding: "6px 10px" }}>{otp.command}</code>
              <button className="btn btn-sm" onClick={() => void navigator.clipboard.writeText(otp.command)}>
                Sao chép lệnh
              </button>
              <span className="muted">Hết hạn lúc: {new Date(otp.expiresAt).toLocaleTimeString("vi-VN")}</span>
            </div>
          )}
        </div>
      )}

      <div className="card chat-container">
        <div className="chat-messages">
          {messages.length === 0 && (
            <div className="muted" style={{ padding: "24px 0", textAlign: "center" }}>
              Chưa có hội thoại nào. Bấm <b>Trợ giúp</b> hoặc dán tin nhắn khách hàng bên dưới để trao đổi trực tiếp với Trợ lý.
            </div>
          )}
          {messages.map((m) => (
            <div key={m.id} className={`chat-bubble ${m.sender === "USER" ? "chat-user" : "chat-agent"}`}>
              <div className="between" style={{ marginBottom: 4 }}>
                <span className="chat-meta">
                  {m.sender === "USER" ? "Bạn" : "Trợ lý"} · {m.channel === "WEB" ? "Web" : "Telegram"}
                </span>
                <div className="row" style={{ gap: 6 }}>
                  <span className="chat-meta">{new Date(m.createdAt).toLocaleTimeString("vi-VN")}</span>
                  {m.sender === "AGENT" && (
                    <button
                      className="btn btn-sm"
                      style={{ padding: "1px 6px", fontSize: 11 }}
                      onClick={() => void navigator.clipboard.writeText(m.content)}
                    >
                      Sao chép
                    </button>
                  )}
                </div>
              </div>
              <div className="chat-text">{m.content}</div>
            </div>
          ))}
          <div ref={bottomRef} />
        </div>

        <div className="chat-quick row">
          <button className="btn btn-sm" disabled={sending} onClick={() => void sendText("/kpi")}>Xem chỉ số (/kpi)</button>
          <button className="btn btn-sm" disabled={sending} onClick={() => void sendText("/list")}>Việc điểm cao (/list)</button>
          <button className="btn btn-sm" disabled={sending} onClick={() => void sendText("/scan")}>Quét việc mới (/scan)</button>
          <button className="btn btn-sm" disabled={sending} onClick={() => void sendText("/help")}>Trợ giúp (/help)</button>
          <button className="btn btn-sm" onClick={() => void load()}>Tải lại</button>
        </div>

        <form className="chat-input-row" onSubmit={handleSubmit}>
          <input
            style={{ flex: 1 }}
            value={input}
            onChange={(e) => setInput(e.target.value)}
            placeholder="Nhập lệnh (/kpi, /goal ..., /reply <tin khách>) hoặc dán tin nhắn khách hàng để soạn trả lời..."
            disabled={sending}
          />
          <button type="submit" className="btn btn-primary" disabled={sending || !input.trim()}>
            {sending ? "Đang xử lý..." : "Gửi"}
          </button>
        </form>
      </div>
    </div>
  );
}
