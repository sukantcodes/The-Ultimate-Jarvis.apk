package main

import (
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	waLog "go.mau.fi/whatsmeow/util/log"
)

func TestBearerMatches(t *testing.T) {
	secret := "super-secret-bearer-token-1234567890"
	if !bearerMatches("Bearer "+secret, secret) {
		t.Fatal("expected exact Bearer token to match")
	}
	if !bearerMatches("bearer "+secret, secret) {
		t.Fatal("expected case-insensitive Bearer scheme to match")
	}
	if bearerMatches("Bearer wrong-token", secret) {
		t.Fatal("expected mismatched token to fail")
	}
	if bearerMatches("Bearer short", "short") {
		t.Fatal("expected tokens shorter than 24 chars to be rejected")
	}
}

func TestResolveSafeMediaPathBlocksTraversal(t *testing.T) {
	root := t.TempDir()
	good := filepath.Join(root, "photo.jpg")
	if err := os.WriteFile(good, []byte("ok"), 0600); err != nil {
		t.Fatal(err)
	}
	got, err := resolveSafeMediaPath(root, "photo.jpg")
	if err != nil || got != good {
		t.Fatalf("expected valid path %q, got %q err=%v", good, got, err)
	}
	if _, err := resolveSafeMediaPath(root, "../../etc/passwd"); err == nil {
		t.Fatal("expected relative traversal to be rejected")
	}
	if _, err := resolveSafeMediaPath(root, "/etc/passwd"); err == nil {
		t.Fatal("expected absolute path outside root to be rejected")
	}
}

func TestComputeBridgeHMACDeterministic(t *testing.T) {
	sig1 := computeBridgeHMAC("test-secret", "1700000000", []byte(`{"ok":true}`))
	sig2 := computeBridgeHMAC("test-secret", "1700000000", []byte(`{"ok":true}`))
	sig3 := computeBridgeHMAC("other-secret", "1700000000", []byte(`{"ok":true}`))
	if len(sig1) != 64 || sig1 != sig2 || sig1 == sig3 {
		t.Fatalf("unexpected HMAC outputs: sig1=%q sig2=%q sig3=%q", sig1, sig2, sig3)
	}
}

func TestAuthMiddlewareAndSQLiteQueries(t *testing.T) {
	storeDir := t.TempDir()
	oldStore := storeDirectory
	storeDirectory = storeDir
	defer func() { storeDirectory = oldStore }()

	ms, err := NewMessageStore()
	if err != nil {
		t.Fatalf("NewMessageStore failed: %v", err)
	}
	defer ms.Close()

	now := time.Now().UTC()
	if err := ms.StoreChat("919876543210@s.whatsapp.net", "Alice", now); err != nil {
		t.Fatal(err)
	}
	if err := ms.StoreMessage("m1", "919876543210@s.whatsapp.net", "919876543210", "Hello JCIE", now, false, "", "", "", nil, nil, nil, 0); err != nil {
		t.Fatal(err)
	}

	token := "test-bridge-bearer-token-24chars-min!"
	bc := NewBridgeController(nil, ms, BridgeConfig{BearerToken: token, StoreDir: storeDir, MediaRoot: storeDir}, waLog.Noop)
	mux := bc.BuildHTTPMux()

	// Public /healthz succeeds without auth.
	rec := httptest.NewRecorder()
	mux.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/healthz", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("expected /healthz 200, got %d", rec.Code)
	}

	// /api/chats requires auth.
	recUnauth := httptest.NewRecorder()
	mux.ServeHTTP(recUnauth, httptest.NewRequest(http.MethodGet, "/api/chats", nil))
	if recUnauth.Code != http.StatusUnauthorized {
		t.Fatalf("expected unauthenticated /api/chats 401, got %d", recUnauth.Code)
	}

	// Authenticated /api/chats returns stored chat.
	reqChats := httptest.NewRequest(http.MethodGet, "/api/chats?q=Alice", nil)
	reqChats.Header.Set("Authorization", "Bearer "+token)
	recChats := httptest.NewRecorder()
	mux.ServeHTTP(recChats, reqChats)
	if recChats.Code != http.StatusOK || !strings.Contains(recChats.Body.String(), "Alice") {
		t.Fatalf("unexpected /api/chats response: code=%d body=%s", recChats.Code, recChats.Body.String())
	}

	// Authenticated /api/contacts finds Alice.
	reqContacts := httptest.NewRequest(http.MethodGet, "/api/contacts?q=919876", nil)
	reqContacts.Header.Set("Authorization", "Bearer "+token)
	recContacts := httptest.NewRecorder()
	mux.ServeHTTP(recContacts, reqContacts)
	if recContacts.Code != http.StatusOK || !strings.Contains(recContacts.Body.String(), "919876543210@s.whatsapp.net") {
		t.Fatalf("unexpected /api/contacts response: code=%d body=%s", recContacts.Code, recContacts.Body.String())
	}

	// Authenticated /api/messages returns Hello JCIE.
	reqMsgs := httptest.NewRequest(http.MethodGet, "/api/messages?query=JCIE", nil)
	reqMsgs.Header.Set("Authorization", "Bearer "+token)
	recMsgs := httptest.NewRecorder()
	mux.ServeHTTP(recMsgs, reqMsgs)
	if recMsgs.Code != http.StatusOK || !strings.Contains(recMsgs.Body.String(), "Hello JCIE") {
		t.Fatalf("unexpected /api/messages response: code=%d body=%s", recMsgs.Code, recMsgs.Body.String())
	}
}
