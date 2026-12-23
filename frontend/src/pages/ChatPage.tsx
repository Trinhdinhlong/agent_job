import { useEffect, useRef, useState } from "react";
import { apiFetch } from "../api/client";

interface RoomMessage {
  id: number;
  department: string;
  agentCode: string;
  speakerName: string;
  sender: string;
  memoryType: string;
  content: string;
  createdAt: string;
}

interface AgentMember {
  code: string;
  name: string;
  role: string;
  department: string;
}

interface OrgStructure {
  FREELANCE: { pm: string; members: AgentMember[] };
  FACEBOOK: { pm: string; members: AgentMember[] };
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

interface ActiveChannel {
  department: "FREELANCE" | "FACEBOOK";
  agentCode: string; // "ROOM" or specific agent code
  label: string;
  subtitle: string;
}

const DEFAULT_CHANNEL: ActiveChannel = {
  department: "FREELANCE",
  agentCode: "ROOM",
  label: "Phòng Freelance (Nhóm)",
  subtitle: "PM Roxy điều phối Scout, Writer, Dev, QA — bộ nhớ cô lập mảng Freelance"
};

export function ChatPage() {
  const [org, setOrg] = useState<OrgStructure | null>(null);
  const [active, setActive] = useState<ActiveChannel>(DEFAULT_CHANNEL);
  const [messages, setMessages] = useState<RoomMessage[]>([]);
  const [tgStatus, setTgStatus] = useState<TelegramStatus | null>(null);
  const [otp, setOtp] = useState<OtpResponse | null>(null);
  const [showTgGuide, setShowTgGuide] = useState(false);
  const [mirrorToGroup, setMirrorToGroup] = useState(true);
  const [input, setInput] = useState("");
  const [sending, setSending] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const bottomRef = useRef<HTMLDivElement | null>(null);

  const loadMeta = async () => {
    try {
      const [orgRes, status] = await Promise.all([
        apiFetch<OrgStructure>("/api/admin/chat/org"),
        apiFetch<TelegramStatus>("/api/admin/chat/telegram-status")
      ]);
      setOrg(orgRes);
      setTgStatus(status);
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  };

  const loadMessages = async (ch: ActiveChannel) => {
    try {
      const msgs = await apiFetch<RoomMessage[]>(
        `/api/admin/chat/room-messages?department=${encodeURIComponent(ch.department)}&agentCode=${encodeURIComponent(ch.agentCode)}`
      );
      setMessages(msgs);
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  };

  useEffect(() => {
    void loadMeta();
  }, []);

  useEffect(() => {
    void loadMessages(active);
  }, [active.department, active.agentCode]);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: "smooth" });
  }, [messages.length]);

  const sendText = async (text: string) => {
    const trimmed = text.trim();
    if (!trimmed || sending) return;
    setErr(null);
    setSending(true);
    try {
      await apiFetch<RoomMessage[]>("/api/admin/chat/room-send", {
        method: "POST",
        body: JSON.stringify({
          department: active.department,
          agentCode: active.agentCode,
          message: trimmed,
          mirrorToGroup: active.agentCode === "ROOM" && mirrorToGroup
        })
      });
      setInput("");
      await loadMessages(active);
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

  const isSelected = (dept: "FREELANCE" | "FACEBOOK", code: string) =>
    active.department === dept && active.agentCode === code;

  const navItemStyle = (selected: boolean): React.CSSProperties => ({
    width: "100%",
    textAlign: "left",
    padding: "7px 10px",
    borderRadius: 6,
    border: selected ? "1px solid #3f3f46" : "1px solid transparent",
    background: selected ? "#1c1c21" : "transparent",
    color: selected ? "#f4f4f5" : "#a1a1aa",
    cursor: "pointer",
    fontSize: 12.5,
    marginBottom: 3,
    display: "block"
  });

  const sectionLabelStyle: React.CSSProperties = {
    fontSize: 10.5,
    fontWeight: 600,
    letterSpacing: "0.06em",
    color: "#71717a",
    margin: "12px 0 6px 6px",
    textTransform: "uppercase"
  };

  return (
    <div>
      <div className="between" style={{ marginBottom: 14 }}>
        <h1 style={{ margin: 0 }}>Văn phòng Đội ngũ Agent</h1>
        <div className="row">
          <span className={`badge ${tgStatus?.connected ? "badge-ok" : "badge-warn"}`}>
            Telegram: {tgStatus?.connected ? `Đã kết nối (${tgStatus.maskedChatId || `${tgStatus.linkedChatsCount} tài khoản`})` : "Chưa kết nối"}
          </span>
          <button className="btn btn-sm" onClick={() => setShowTgGuide((v) => !v)}>
            {showTgGuide ? "Ẩn cài đặt Nhóm Telegram" : "Cài đặt Nhóm Telegram (Roxy + Hana)"}
          </button>
          <button className="btn btn-sm" onClick={() => void generateOtp()}>
            Tạo mã OTP
          </button>
        </div>
      </div>

      {err && <div className="alert alert-err">{err}</div>}

      {showTgGuide && (
        <div className="card">
          <h3>Kết nối Nhóm Telegram chung cho Roxy &amp; Hana (Cách 2)</h3>
          <div className="muted" style={{ lineHeight: 1.7 }}>
            1. Tạo thêm 1 bot thứ 2 trên <code>@BotFather</code> cho <b>Hana (PM Facebook)</b> và đặt avatar riêng.<br />
            2. Tạo 1 nhóm Telegram chung, thêm cả bot <b>Roxy</b> và bot <b>Hana</b> vào nhóm. Vào <code>@BotFather</code> → <code>/setprivacy</code> → <b>Disable</b> cho bot Roxy để đọc tin nhắn của Sếp trong nhóm.<br />
            3. Điền thêm 2 biến vào file <code>.env</code> và restart Docker: <code>TELEGRAM_HANA_BOT_TOKEN=&lt;token_hana&gt;</code> và <code>TELEGRAM_GROUP_CHAT_ID=&lt;id_nhóm_bắt_đầu_bằng_-100...&gt;</code>.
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

      <div style={{ display: "grid", gridTemplateColumns: "250px 1fr", gap: 14, alignItems: "start" }}>
        {/* Left Pane: Department Rooms & Direct 1-on-1 Agents */}
        <div className="card" style={{ padding: 10 }}>
          <div style={{ ...sectionLabelStyle, marginTop: 2 }}>Nhóm phòng ban</div>
          <button
            style={navItemStyle(isSelected("FREELANCE", "ROOM"))}
            onClick={() => setActive(DEFAULT_CHANNEL)}
          >
            # Phòng Freelance (Nhóm)
            <div className="muted" style={{ fontSize: 11 }}>PM Roxy + 4 chuyên viên</div>
          </button>
          <button
            style={navItemStyle(isSelected("FACEBOOK", "ROOM"))}
            onClick={() =>
              setActive({
                department: "FACEBOOK",
                agentCode: "ROOM",
                label: "Phòng Facebook (Nhóm)",
                subtitle: "PM Hana điều phối Analyst, Content, Growth — bộ nhớ cô lập mảng Facebook"
              })
            }
          >
            # Phòng Facebook (Nhóm)
            <div className="muted" style={{ fontSize: 11 }}>PM Hana + 3 chuyên viên</div>
          </button>

          <div style={sectionLabelStyle}>Freelance — Nhắn riêng</div>
          {(org?.FREELANCE.members || []).map((m) => (
            <button
              key={m.code}
              style={navItemStyle(isSelected("FREELANCE", m.code))}
              onClick={() =>
                setActive({
                  department: "FREELANCE",
                  agentCode: m.code,
                  label: m.name,
                  subtitle: m.role
                })
              }
            >
              {m.name}
              <div className="muted" style={{ fontSize: 11 }}>{m.role}</div>
            </button>
          ))}

          <div style={sectionLabelStyle}>Facebook — Nhắn riêng</div>
          {(org?.FACEBOOK.members || []).map((m) => (
            <button
              key={m.code}
              style={navItemStyle(isSelected("FACEBOOK", m.code))}
              onClick={() =>
                setActive({
                  department: "FACEBOOK",
                  agentCode: m.code,
                  label: m.name,
                  subtitle: m.role
                })
              }
            >
              {m.name}
              <div className="muted" style={{ fontSize: 11 }}>{m.role}</div>
            </button>
          ))}
        </div>

        {/* Right Pane: Isolated Room / Direct Chat */}
        <div className="card chat-container" style={{ margin: 0 }}>
          <div className="between" style={{ paddingBottom: 10, marginBottom: 10, borderBottom: "1px solid var(--border)" }}>
            <div>
              <div style={{ fontWeight: 600, fontSize: 14 }}>{active.label}</div>
              <div className="muted" style={{ fontSize: 12 }}>{active.subtitle}</div>
            </div>
            <div className="row">
              <span className="badge badge-info">
                Bộ nhớ cô lập: {active.department}
              </span>
              {active.agentCode === "ROOM" && (
                <label className="muted" style={{ fontSize: 12, display: "flex", alignItems: "center", gap: 5 }}>
                  <input
                    type="checkbox"
                    checked={mirrorToGroup}
                    onChange={(e) => setMirrorToGroup(e.target.checked)}
                  />
                  Phát nhóm Telegram
                </label>
              )}
              <button className="btn btn-sm" onClick={() => void loadMessages(active)}>Tải lại</button>
            </div>
          </div>

          <div className="chat-messages">
            {messages.length === 0 && (
              <div className="muted" style={{ padding: "28px 0", textAlign: "center" }}>
                Chưa có trao đổi nào trong kênh <b>{active.label}</b>. Sếp nhắn lệnh bên dưới để bắt đầu!
              </div>
            )}
            {messages.map((m) => (
              <div key={m.id} className={`chat-bubble ${m.sender === "USER" ? "chat-user" : "chat-agent"}`}>
                <div className="between" style={{ marginBottom: 4 }}>
                  <span className="chat-meta">
                    <b>{m.speakerName}</b>
                    {m.memoryType === "LEARNED_RULE" ? " · Quy tắc đã ghi nhớ" : ""}
                  </span>
                  <div className="row" style={{ gap: 6 }}>
                    <span className="chat-meta">{new Date(m.createdAt).toLocaleTimeString("vi-VN")}</span>
                    {m.sender !== "USER" && (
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

          <form onSubmit={handleSubmit} className="chat-input-row" style={{ marginTop: 10 }}>
            <input
              style={{ flex: 1 }}
              value={input}
              onChange={(e) => setInput(e.target.value)}
              disabled={sending}
              placeholder={
                active.agentCode === "ROOM"
                  ? `Giao việc cho ${active.label}...`
                  : `Nhắn riêng với ${active.label}...`
              }
            />
            <button type="submit" className="btn btn-primary" disabled={sending || !input.trim()}>
              {sending ? "Đang xử lý..." : "Gửi"}
            </button>
          </form>
        </div>
      </div>
    </div>
  );
}
