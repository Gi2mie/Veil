package main

import (
	"io"
	"net"
	"testing"
	"time"
)

type duplexTestConn struct {
	net.Conn
}

func (duplexTestConn) CloseWrite() error { return nil }

func TestRelayReleasesWhenPeerClosesFirst(t *testing.T) {
	client, clientSide := net.Pipe()
	peer, peerSide := net.Pipe()
	defer clientSide.Close()
	defer peerSide.Close()

	done := make(chan struct{})
	go func() {
		relayStreams(client, duplexTestConn{peer})
		close(done)
	}()

	response := []byte("test response")
	sent := make(chan error, 1)
	go func() {
		_, err := peerSide.Write(response)
		peerSide.Close()
		sent <- err
	}()
	clientSide.SetReadDeadline(time.Now().Add(2 * time.Second))
	got, err := io.ReadAll(clientSide)
	if err != nil || string(got) != string(response) {
		t.Fatalf("relay response: %q, %v", got, err)
	}
	if err := <-sent; err != nil {
		t.Fatal(err)
	}
	select {
	case <-done:
	case <-time.After(time.Second):
		t.Fatal("relay left the upload goroutine running after the remote closed")
	}
}
