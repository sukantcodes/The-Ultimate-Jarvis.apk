package main

import (
	"bytes"
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"crypto/subtle"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/types"
	waLog "go.mau.fi/whatsmeow/util/log"
)

// BridgeConfig holds runtime configuration injected via environment variables.
type BridgeConfig struct {
	Port            int
	StoreDir        string
	MediaRoot       string
	BearerToken     string
	WorkerIngestURL string
	BridgeHmacKey   string
	AccountUserID   string
}

// BridgeController tracks live WhatsApp connection and QR pairing state safely across goroutines.
type BridgeController struct {
	mu                sync.RWMutex
	client            *whatsmeow.Client
	messageStore      *MessageStore
	cfg               BridgeConfig
	logger            waLog.Logger
	state             string // disconnected | pairing | connecting | connected | reconnecting | error
	qrCode            string
	qrExpiresAt       time.Time
	lastSyncAt        time.Time
	lastError         string
	reconnectAttempts int
	pairingCancel     context.CancelFunc
	httpClient        *http.Client
}

func NewBridgeController(client *whatsmeow.Client, store *MessageStore, cfg BridgeConfig, logger waLog.Logger) *BridgeController {
	return &BridgeController{
		client:       client,
		messageStore: store,
		cfg:          cfg,
		logger:       logger,
		state:        "disconnected",
		httpClient:   &http.Client{Timeout: 10 * time.Second},
	}
}

func (bc *BridgeController) setState(state, errMsg string) {
	bc.mu.Lock()
	defer bc.mu.Unlock()
	bc.state = state
	bc.lastError = errMsg
	if state == "connected" {
		bc.qrCode = ""
		bc.qrExpiresAt = time.Time{}
		bc.reconnectAttempts = 0
		bc.lastSyncAt = time.Now().UTC()
	}
}

func (bc *BridgeController) setQR(code string, ttl time.Duration) {
	bc.mu.Lock()
	defer bc.mu.Unlock()
	bc.state = "pairing"
	bc.qrCode = code
	bc.qrExpiresAt = time.Now().UTC().Add(ttl)
	bc.lastError = ""
}

func (bc *BridgeController) markSync() {
	bc.mu.Lock()
	defer bc.mu.Unlock()
	bc.lastSyncAt = time.Now().UTC()
}

func (bc *BridgeController) isConnected() bool {
	return bc.client != nil && bc.client.IsConnected() && bc.client.Store.ID != nil
}

func (bc *BridgeController) phoneJID() string {
	if bc.client == nil || bc.client.Store.ID == nil {
		return ""
	}
	return bc.client.Store.ID.String()
}

// StartInitialConnection restores an existing whatsmeow session automatically,
// or remains in `disconnected` until `/api/pairing/start` is invoked.
func (bc *BridgeController) StartInitialConnection() {
	if bc.client.Store.ID == nil {
		bc.setState("disconnected", "")
		bc.logger.Infof("No existing WhatsApp session found. Ready for guided QR pairing via /api/pairing/start.")
		return
	}
	bc.setState("connecting", "")
	go func() {
		if err := bc.client.Connect(); err != nil {
			bc.setState("error", fmt.Sprintf("Initial connect failed: %v", err))
			return
		}
		if bc.isConnected() {
			bc.setState("connected", "")
		}
	}()
}

// StartQRPairing opens a fresh whatsmeow QR channel and exposes the live code via GET /api/pairing.
func (bc *BridgeController) StartQRPairing() error {
	bc.mu.Lock()
	if bc.pairingCancel != nil {
		bc.pairingCancel()
		bc.pairingCancel = nil
	}
	if bc.client.Store.ID != nil && bc.client.IsConnected() {
		bc.mu.Unlock()
		return nil
	}
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Minute)
	bc.pairingCancel = cancel
	bc.state = "connecting"
	bc.qrCode = ""
	bc.lastError = ""
	bc.mu.Unlock()

	qrChan, err := bc.client.GetQRChannel(ctx)
	if err != nil {
		cancel()
		bc.setState("error", fmt.Sprintf("Failed to open QR channel: %v", err))
		return err
	}
	if !bc.client.IsConnected() {
		if err := bc.client.Connect(); err != nil {
			cancel()
			bc.setState("error", fmt.Sprintf("Failed to connect to WhatsApp: %v", err))
			return err
		}
	}

	go func() {
		defer cancel()
		for evt := range qrChan {
			switch evt.Event {
			case "code":
				ttl := evt.Timeout
				if ttl <= 0 {
					ttl = 60 * time.Second
				}
				bc.setQR(evt.Code, ttl)
				bc.logger.Infof("Generated fresh QR pairing code (TTL %ds).", int(ttl.Seconds()))
			case "success":
				bc.setState("connected", "")
				bc.logger.Infof("WhatsApp QR pairing succeeded.")
				return
			case "timeout":
				bc.setState("disconnected", "QR pairing timed out. Start pairing again.")
				return
			default:
				if evt.Error != nil {
					bc.setState("error", evt.Error.Error())
					return
				}
			}
		}
	}()

	return nil
}

// Reconnect safely attempts to restore the session without losing stored credentials.
func (bc *BridgeController) Reconnect() error {
	bc.mu.Lock()
	bc.reconnectAttempts++
	bc.state = "reconnecting"
	bc.mu.Unlock()

	if bc.client.Store.ID == nil {
		bc.setState("disconnected", "No paired session exists; start QR pairing first.")
		return fmt.Errorf("no paired session")
	}
	bc.client.Disconnect()
	time.Sleep(500 * time.Millisecond)
	if err := bc.client.Connect(); err != nil {
		bc.setState("error", err.Error())
		return err
	}
	return nil
}

// DisconnectAndLogout revokes the linked WhatsApp device session and clears pairing state.
func (bc *BridgeController) DisconnectAndLogout(ctx context.Context) error {
	bc.mu.Lock()
	if bc.pairingCancel != nil {
		bc.pairingCancel()
		bc.pairingCancel = nil
	}
	bc.qrCode = ""
	bc.qrExpiresAt = time.Time{}
	bc.mu.Unlock()

	var logoutErr error
	if bc.client.Store.ID != nil {
		logoutErr = bc.client.Logout()
	}
	bc.client.Disconnect()
	bc.setState("disconnected", "")
	return logoutErr
}

// ForwardIncomingEvent sends an HMAC-SHA256-signed metadata/text envelope to the JCIE worker.
func (bc *BridgeController) ForwardIncomingEvent(eventID, chatJID, senderJID, contactLabel, text, mediaType string, timestamp time.Time, fromSelf bool) {
	bc.markSync()
	if bc.cfg.WorkerIngestURL == "" || bc.cfg.BridgeHmacKey == "" || bc.cfg.AccountUserID == "" {
		return
	}
	payload := map[string]any{
		"user_id":           bc.cfg.AccountUserID,
		"external_event_id": eventID,
		"conversation_id":   chatJID,
		"contact_id":        senderJID,
		"contact_label":     contactLabel,
		"message_type":      nonEmpty(mediaType, "text"),
		"text_untrusted":    truncateUTF8(text, 2000),
		"sender_is_self":    fromSelf,
		"timestamp":         timestamp.UTC().Format(time.RFC3339),
	}
	raw, err := json.Marshal(payload)
	if err != nil {
		return
	}
	ts := strconv.FormatInt(time.Now().Unix(), 10)
	sig := computeBridgeHMAC(bc.cfg.BridgeHmacKey, ts, raw)

	go func() {
		req, err := http.NewRequest(http.MethodPost, bc.cfg.WorkerIngestURL, bytes.NewReader(raw))
		if err != nil {
			return
		}
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-JCIE-Timestamp", ts)
		req.Header.Set("X-JCIE-Signature", "sha256="+sig)
		resp, err := bc.httpClient.Do(req)
		if err == nil {
			_ = resp.Body.Close()
		}
	}()
}

func computeBridgeHMAC(secret, ts string, body []byte) string {
	mac := hmac.New(sha256.New, []byte(secret))
	mac.Write([]byte(ts))
	mac.Write([]byte("."))
	mac.Write(body)
	return hex.EncodeToString(mac.Sum(nil))
}

func bearerMatches(authHeader, expectedToken string) bool {
	if len(expectedToken) < 24 {
		return false
	}
	parts := strings.Fields(authHeader)
	if len(parts) != 2 || !strings.EqualFold(parts[0], "Bearer") {
		return false
	}
	gotHash := sha256.Sum256([]byte(parts[1]))
	expHash := sha256.Sum256([]byte(expectedToken))
	return subtle.ConstantTimeCompare(gotHash[:], expHash[:]) == 1
}

// resolveSafeMediaPath prevents path traversal outside the configured media root directory.
func resolveSafeMediaPath(mediaRoot, requested string) (string, error) {
	if strings.TrimSpace(requested) == "" {
		return "", nil
	}
	absRoot, err := filepath.Abs(mediaRoot)
	if err != nil {
		return "", err
	}
	cleanReq := filepath.Clean(requested)
	var candidate string
	if filepath.IsAbs(cleanReq) {
		candidate = cleanReq
	} else {
		candidate = filepath.Join(absRoot, cleanReq)
	}
	absCandidate, err := filepath.Abs(candidate)
	if err != nil {
		return "", err
	}
	if absCandidate != absRoot && !strings.HasPrefix(absCandidate, absRoot+string(os.PathSeparator)) {
		return "", fmt.Errorf("media path escapes allowed media root")
	}
	return absCandidate, nil
}

func nonEmpty(val, fallback string) string {
	if strings.TrimSpace(val) == "" {
		return fallback
	}
	return val
}

func truncateUTF8(s string, maxChars int) string {
	r := []rune(s)
	if len(r) <= maxChars {
		return s
	}
	return string(r[:maxChars])
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func clampQueryInt(q string, fallback, minVal, maxVal int) int {
	n, err := strconv.Atoi(q)
	if err != nil {
		return fallback
	}
	if n < minVal {
		return minVal
	}
	if n > maxVal {
		return maxVal
	}
	return n
}

func (bc *BridgeController) requireAuth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if !bearerMatches(r.Header.Get("Authorization"), bc.cfg.BearerToken) {
			w.Header().Set("WWW-Authenticate", "Bearer")
			writeJSON(w, http.StatusUnauthorized, map[string]any{"ok": false, "error": "unauthorized"})
			return
		}
		next(w, r)
	}
}

func (bc *BridgeController) BuildHTTPMux() *http.ServeMux {
	mux := http.NewServeMux()

	// Unauthenticated minimal liveness probe for container orchestrators (zero metadata leaked).
	mux.HandleFunc("/healthz", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true})
	})

	// Authenticated full bridge health matching jcie-api & jcie-worker contracts.
	mux.HandleFunc("/health", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		bc.mu.RLock()
		state := bc.state
		lastErr := bc.lastError
		lastSync := bc.lastSyncAt
		attempts := bc.reconnectAttempts
		bc.mu.RUnlock()

		connected := bc.isConnected()
		if connected {
			state = "connected"
		}
		var syncStr any
		if !lastSync.IsZero() {
			syncStr = lastSync.Format(time.RFC3339)
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":                 true,
			"upstream":           "lharries/whatsapp-mcp",
			"official":           false,
			"state":              state,
			"whatsapp_connected": connected,
			"phone_jid":          bc.phoneJID(),
			"last_sync_at":       syncStr,
			"reconnect_attempts": attempts,
			"last_error":         lastErr,
		})
	}))

	// Pairing endpoints exposing real whatsmeow QR codes securely over authenticated HTTPS.
	mux.HandleFunc("/api/pairing", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		bc.mu.RLock()
		state := bc.state
		qr := bc.qrCode
		exp := bc.qrExpiresAt
		bc.mu.RUnlock()

		if bc.isConnected() {
			state = "connected"
			qr = ""
		}
		expiresIn := 0
		if qr != "" && !exp.IsZero() {
			if rem := int(time.Until(exp).Seconds()); rem > 0 {
				expiresIn = rem
			} else {
				qr = ""
			}
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":                 true,
			"state":              state,
			"qr_code":            qr,
			"expires_in_seconds": expiresIn,
			"paired_jid":         bc.phoneJID(),
		})
	}))

	mux.HandleFunc("/api/pairing/start", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		if err := bc.StartQRPairing(); err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": err.Error()})
			return
		}
		// Give whatsmeow a brief window to emit the first QR code synchronously.
		deadline := time.Now().Add(3 * time.Second)
		for time.Now().Before(deadline) {
			bc.mu.RLock()
			qr := bc.qrCode
			state := bc.state
			exp := bc.qrExpiresAt
			bc.mu.RUnlock()
			if qr != "" || state == "connected" || state == "error" {
				rem := 0
				if !exp.IsZero() {
					if s := int(time.Until(exp).Seconds()); s > 0 {
						rem = s
					}
				}
				writeJSON(w, http.StatusOK, map[string]any{"ok": true, "state": state, "qr_code": qr, "expires_in_seconds": rem})
				return
			}
			time.Sleep(150 * time.Millisecond)
		}
		bc.mu.RLock()
		state := bc.state
		bc.mu.RUnlock()
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "state": state, "qr_code": "", "expires_in_seconds": 0})
	}))

	mux.HandleFunc("/api/reconnect", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		if err := bc.Reconnect(); err != nil {
			writeJSON(w, http.StatusConflict, map[string]any{"ok": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "state": "reconnecting"})
	}))

	mux.HandleFunc("/api/disconnect", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
		defer cancel()
		err := bc.DisconnectAndLogout(ctx)
		if err != nil {
			writeJSON(w, http.StatusOK, map[string]any{"ok": true, "state": "disconnected", "warning": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "state": "disconnected"})
	}))

	// 1. search_contacts
	mux.HandleFunc("/api/contacts", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		q := strings.TrimSpace(r.URL.Query().Get("q"))
		limit := clampQueryInt(r.URL.Query().Get("limit"), 25, 1, 100)
		pattern := "%" + q + "%"
		rows, err := bc.messageStore.db.Query(
			`SELECT jid, COALESCE(name, jid) FROM chats WHERE jid NOT LIKE '%@g.us' AND (LOWER(name) LIKE LOWER(?) OR LOWER(jid) LIKE LOWER(?)) ORDER BY last_message_time DESC LIMIT ?`,
			pattern, pattern, limit,
		)
		if err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": "db_error"})
			return
		}
		defer rows.Close()
		contacts := make([]map[string]any, 0)
		for rows.Next() {
			var jid, name string
			if err := rows.Scan(&jid, &name); err == nil {
				contacts = append(contacts, map[string]any{"id": jid, "jid": jid, "phone_number": strings.Split(jid, "@")[0], "label": name})
			}
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "contacts": contacts})
	}))

	// 2. list_chats
	mux.HandleFunc("/api/chats", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		q := strings.TrimSpace(r.URL.Query().Get("q"))
		limit := clampQueryInt(r.URL.Query().Get("limit"), 20, 1, 50)
		page := clampQueryInt(r.URL.Query().Get("page"), 0, 0, 500)
		offset := page * limit
		pattern := "%" + q + "%"
		rows, err := bc.messageStore.db.Query(
			`SELECT c.jid, COALESCE(c.name, c.jid), c.last_message_time,
			        (SELECT m.content FROM messages m WHERE m.chat_jid = c.jid ORDER BY m.timestamp DESC LIMIT 1)
			 FROM chats c
			 WHERE (? = '' OR LOWER(c.name) LIKE LOWER(?) OR LOWER(c.jid) LIKE LOWER(?))
			 ORDER BY c.last_message_time DESC LIMIT ? OFFSET ?`,
			q, pattern, pattern, limit, offset,
		)
		if err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": "db_error"})
			return
		}
		defer rows.Close()
		chats := make([]map[string]any, 0)
		for rows.Next() {
			var jid, name string
			var lastTime time.Time
			var lastMsg sql.NullString
			if err := rows.Scan(&jid, &name, &lastTime, &lastMsg); err == nil {
				chats = append(chats, map[string]any{
					"id": jid, "jid": jid, "label": name, "is_group": strings.HasSuffix(jid, "@g.us"),
					"lastMessageAt": lastTime.UTC().Format(time.RFC3339),
					"last_message":  truncateUTF8(lastMsg.String, 200),
				})
			}
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "chats": chats})
	}))

	// 3. get_chat
	mux.HandleFunc("/api/chat", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		jid := strings.TrimSpace(r.URL.Query().Get("jid"))
		if jid == "" {
			writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "jid_required"})
			return
		}
		var name string
		var lastTime time.Time
		err := bc.messageStore.db.QueryRow(`SELECT COALESCE(name, jid), last_message_time FROM chats WHERE jid = ?`, jid).Scan(&name, &lastTime)
		if err == sql.ErrNoRows {
			writeJSON(w, http.StatusNotFound, map[string]any{"ok": false, "error": "chat_not_found"})
			return
		}
		if err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": "db_error"})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "chat": map[string]any{"jid": jid, "name": name, "is_group": strings.HasSuffix(jid, "@g.us"), "last_message_time": lastTime.UTC().Format(time.RFC3339)}})
	}))

	// 4. get_direct_chat_by_contact
	mux.HandleFunc("/api/direct-chat", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		phone := strings.TrimSpace(r.URL.Query().Get("phone"))
		if phone == "" {
			writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "phone_required"})
			return
		}
		pattern := "%" + phone + "%"
		var jid, name string
		var lastTime time.Time
		err := bc.messageStore.db.QueryRow(`SELECT jid, COALESCE(name, jid), last_message_time FROM chats WHERE jid NOT LIKE '%@g.us' AND jid LIKE ? ORDER BY last_message_time DESC LIMIT 1`, pattern).Scan(&jid, &name, &lastTime)
		if err == sql.ErrNoRows {
			writeJSON(w, http.StatusNotFound, map[string]any{"ok": false, "error": "chat_not_found"})
			return
		}
		if err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": "db_error"})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "chat": map[string]any{"jid": jid, "name": name, "last_message_time": lastTime.UTC().Format(time.RFC3339)}})
	}))

	// 5. get_contact_chats
	mux.HandleFunc("/api/contact-chats", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		jid := strings.TrimSpace(r.URL.Query().Get("jid"))
		if jid == "" {
			writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "jid_required"})
			return
		}
		limit := clampQueryInt(r.URL.Query().Get("limit"), 20, 1, 50)
		senderPart := strings.Split(jid, "@")[0]
		rows, err := bc.messageStore.db.Query(
			`SELECT DISTINCT c.jid, COALESCE(c.name, c.jid), c.last_message_time
			 FROM chats c LEFT JOIN messages m ON m.chat_jid = c.jid
			 WHERE c.jid = ? OR m.sender = ?
			 ORDER BY c.last_message_time DESC LIMIT ?`,
			jid, senderPart, limit,
		)
		if err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": "db_error"})
			return
		}
		defer rows.Close()
		chats := make([]map[string]any, 0)
		for rows.Next() {
			var cj, cn string
			var lt time.Time
			if err := rows.Scan(&cj, &cn, &lt); err == nil {
				chats = append(chats, map[string]any{"jid": cj, "name": cn, "last_message_time": lt.UTC().Format(time.RFC3339)})
			}
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "chats": chats})
	}))

	// 6. get_last_interaction
	mux.HandleFunc("/api/last-interaction", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		jid := strings.TrimSpace(r.URL.Query().Get("jid"))
		if jid == "" {
			writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "jid_required"})
			return
		}
		senderPart := strings.Split(jid, "@")[0]
		var id, chatJID, sender, content string
		var ts time.Time
		var fromMe bool
		err := bc.messageStore.db.QueryRow(
			`SELECT id, chat_jid, sender, content, timestamp, is_from_me FROM messages WHERE chat_jid = ? OR sender = ? ORDER BY timestamp DESC LIMIT 1`,
			jid, senderPart,
		).Scan(&id, &chatJID, &sender, &content, &ts, &fromMe)
		if err == sql.ErrNoRows {
			writeJSON(w, http.StatusOK, map[string]any{"ok": true, "message": nil})
			return
		}
		if err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": "db_error"})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"ok": true,
			"message": map[string]any{
				"id": id, "chat_jid": chatJID, "sender": sender, "fromSelf": fromMe,
				"text": truncateUTF8(content, 1000), "timestamp": ts.UTC().Format(time.RFC3339),
			},
		})
	}))

	// 7. list_messages
	mux.HandleFunc("/api/messages", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		chatJID := strings.TrimSpace(r.URL.Query().Get("chat_jid"))
		queryText := strings.TrimSpace(r.URL.Query().Get("query"))
		sender := strings.TrimSpace(r.URL.Query().Get("sender"))
		limit := clampQueryInt(r.URL.Query().Get("limit"), 20, 1, 50)
		page := clampQueryInt(r.URL.Query().Get("page"), 0, 0, 500)
		offset := page * limit

		rows, err := bc.messageStore.db.Query(
			`SELECT id, chat_jid, sender, content, timestamp, is_from_me, COALESCE(media_type, '')
			 FROM messages
			 WHERE (? = '' OR chat_jid = ?)
			   AND (? = '' OR LOWER(content) LIKE LOWER(?))
			   AND (? = '' OR sender = ?)
			 ORDER BY timestamp DESC LIMIT ? OFFSET ?`,
			chatJID, chatJID, queryText, "%"+queryText+"%", sender, sender, limit, offset,
		)
		if err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": "db_error"})
			return
		}
		defer rows.Close()
		msgs := make([]map[string]any, 0)
		for rows.Next() {
			var id, cj, snd, content, mType string
			var ts time.Time
			var fromMe bool
			if err := rows.Scan(&id, &cj, &snd, &content, &ts, &fromMe, &mType); err == nil {
				msgs = append(msgs, map[string]any{
					"id": id, "chat_jid": cj, "sender": snd, "fromSelf": fromMe,
					"media_type": mType, "text": truncateUTF8(content, 1000),
					"timestamp": ts.UTC().Format(time.RFC3339),
				})
			}
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "messages": msgs})
	}))

	// 8. get_message_context
	mux.HandleFunc("/api/message-context", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		msgID := strings.TrimSpace(r.URL.Query().Get("id"))
		if msgID == "" {
			writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "id_required"})
			return
		}
		before := clampQueryInt(r.URL.Query().Get("before"), 5, 0, 20)
		after := clampQueryInt(r.URL.Query().Get("after"), 5, 0, 20)
		var chatJID, sender, content string
		var ts time.Time
		var fromMe bool
		err := bc.messageStore.db.QueryRow(
			`SELECT chat_jid, sender, content, timestamp, is_from_me FROM messages WHERE id = ? LIMIT 1`, msgID,
		).Scan(&chatJID, &sender, &content, &ts, &fromMe)
		if err == sql.ErrNoRows {
			writeJSON(w, http.StatusNotFound, map[string]any{"ok": false, "error": "message_not_found"})
			return
		}
		if err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": "db_error"})
			return
		}
		fetchSide := func(op, order string, lim int) []map[string]any {
			out := make([]map[string]any, 0)
			if lim == 0 {
				return out
			}
			rows, err := bc.messageStore.db.Query(
				fmt.Sprintf(`SELECT id, sender, content, timestamp, is_from_me FROM messages WHERE chat_jid = ? AND timestamp %s ? ORDER BY timestamp %s LIMIT ?`, op, order),
				chatJID, ts, lim,
			)
			if err != nil {
				return out
			}
			defer rows.Close()
			for rows.Next() {
				var id, s, c string
				var t time.Time
				var fm bool
				if err := rows.Scan(&id, &s, &c, &t, &fm); err == nil {
					out = append(out, map[string]any{"id": id, "sender": s, "fromSelf": fm, "text": truncateUTF8(c, 1000), "timestamp": t.UTC().Format(time.RFC3339)})
				}
			}
			return out
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":      true,
			"message": map[string]any{"id": msgID, "chat_jid": chatJID, "sender": sender, "fromSelf": fromMe, "text": truncateUTF8(content, 1000), "timestamp": ts.UTC().Format(time.RFC3339)},
			"before":  fetchSide("<", "DESC", before),
			"after":   fetchSide(">", "ASC", after),
		})
	}))

	// 9-11. send_message / send_file / send_audio_message (path-traversal protected, metadata-only logging)
	mux.HandleFunc("/api/send", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		r.Body = http.MaxBytesReader(w, r.Body, 64*1024)
		var req SendMessageRequest
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "invalid_json"})
			return
		}
		req.Recipient = strings.TrimSpace(req.Recipient)
		if req.Recipient == "" || (req.Message == "" && req.MediaPath == "") {
			writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "recipient_and_content_required"})
			return
		}
		safeMediaPath, err := resolveSafeMediaPath(bc.cfg.MediaRoot, req.MediaPath)
		if err != nil {
			writeJSON(w, http.StatusForbidden, map[string]any{"ok": false, "error": "invalid_media_path"})
			return
		}
		bc.logger.Infof("Dispatching outbound WhatsApp message (text_len=%d, has_media=%v)", len(req.Message), safeMediaPath != "")
		success, statusMsg := sendWhatsAppMessage(bc.client, req.Recipient, req.Message, safeMediaPath)
		if !success {
			writeJSON(w, http.StatusBadGateway, map[string]any{"ok": false, "success": false, "message": statusMsg})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "success": true, "message": statusMsg, "message_id": types.EmptyJID.String()})
	}))

	// 12. download_media
	mux.HandleFunc("/api/download", bc.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"ok": false, "error": "method_not_allowed"})
			return
		}
		r.Body = http.MaxBytesReader(w, r.Body, 16*1024)
		var req DownloadMediaRequest
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "invalid_json"})
			return
		}
		if strings.TrimSpace(req.MessageID) == "" || strings.TrimSpace(req.ChatJID) == "" {
			writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "message_id_and_chat_jid_required"})
			return
		}
		if strings.Contains(req.ChatJID, "..") || strings.ContainsAny(req.ChatJID, "/\\") {
			writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "invalid_chat_jid"})
			return
		}
		success, mediaType, filename, path, err := downloadMedia(bc.client, bc.messageStore, req.MessageID, req.ChatJID)
		if !success || err != nil {
			errMsg := "download_failed"
			if err != nil {
				errMsg = err.Error()
			}
			writeJSON(w, http.StatusInternalServerError, DownloadMediaResponse{Success: false, Message: errMsg})
			return
		}
		writeJSON(w, http.StatusOK, DownloadMediaResponse{Success: true, Message: "Downloaded " + mediaType, Filename: filename, Path: path})
	}))

	return mux
}
