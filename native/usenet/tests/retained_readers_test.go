// This test runs inside the pinned upstream engine package against its loopback fixtures.
package engine

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/NuvioMedia/nuvio-usenet-engine/internal/testsupport/nntpserver"
)

// An app reader may outlive the player that started it, as with Cast or a download.
// Opening a third item must preserve both leases until one of their owners releases it.
func TestReSeqRetainedReadersCanSeekAfterRejectedThirdOpen(t *testing.T) {
	video := payload(512 << 10)
	manifest, articles := fixture([]inputFile{{"feature.mkv", video, nil}})
	provider, err := nntpserver.New(nntpserver.Config{Articles: articles})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { provider.Close() })
	nzb := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		io.WriteString(w, manifest)
	}))
	t.Cleanup(nzb.Close)
	engine := NewServer(context.Background(), "fixture", nil, nzb.Client())
	t.Cleanup(engine.Close)
	server := httptest.NewServer(engine)
	t.Cleanup(server.Close)

	type stream struct{ ID, Path string }
	open := func(keep *string, wantStatus int) stream {
		t.Helper()
		body, err := json.Marshal(OpenRequest{
			NZBURL: nzb.URL, Servers: []string{"nntp://" + provider.Addr() + "/1"},
			KeepSessionID: keep, Config: Config{AllowPrivateNetwork: true},
		})
		if err != nil {
			t.Fatal(err)
		}
		request := httptest.NewRequest(http.MethodPost, "/sessions", bytes.NewReader(body))
		request.Header.Set("Authorization", "Bearer fixture")
		response := httptest.NewRecorder()
		engine.ServeHTTP(response, request)
		if response.Code != wantStatus {
			t.Fatalf("open returned %d, want %d: %s", response.Code, wantStatus, response.Body)
		}
		var opened stream
		if wantStatus == http.StatusOK {
			if err := json.NewDecoder(response.Body).Decode(&opened); err != nil || opened.ID == "" || opened.Path == "" {
				t.Fatalf("invalid session response: %+v, %v", opened, err)
			}
		}
		return opened
	}
	seek := func(item stream) {
		t.Helper()
		req, err := http.NewRequest(http.MethodGet, server.URL+item.Path, nil)
		if err != nil {
			t.Fatal(err)
		}
		req.Header.Set("Range", "bytes=65536-69631")
		res, err := server.Client().Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		got, err := io.ReadAll(res.Body)
		if err != nil || res.StatusCode != http.StatusPartialContent || !bytes.Equal(got, video[65536:69632]) {
			t.Fatalf("retained reader seek returned %d / %d bytes: %v", res.StatusCode, len(got), err)
		}
	}

	cast := open(nil, http.StatusOK)
	download := open(&cast.ID, http.StatusOK)
	open(nil, http.StatusConflict)
	seek(cast)
	seek(download)

	release := httptest.NewRequest(http.MethodDelete, "/sessions/"+download.ID, nil)
	release.Header.Set("Authorization", "Bearer fixture")
	closed := httptest.NewRecorder()
	engine.ServeHTTP(closed, release)
	if closed.Code != http.StatusNoContent && closed.Code != http.StatusOK {
		t.Fatalf("release returned %d", closed.Code)
	}
	player := open(&cast.ID, http.StatusOK)
	seek(cast)
	seek(player)
}
