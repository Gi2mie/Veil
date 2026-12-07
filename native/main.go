package main

import (
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"os"
	"strconv"
	"time"

	"github.com/xjasonlyu/tun2socks/v2/core"
	"github.com/xjasonlyu/tun2socks/v2/core/adapter"
	"github.com/xjasonlyu/tun2socks/v2/core/device/fdbased"
	"golang.org/x/sys/unix"
)

const mtu = 1500

type tunnel struct {
	relay    *net.UnixAddr
	dns      *nameTable
	slots    chan struct{}
	dnsSlots chan struct{}
}

func main() {
	if len(os.Args) != 3 {
		log.Fatal("expected TUN socket and relay name")
	}
	fd, err := receiveTun(os.Args[1])
	if err != nil {
		log.Fatal(err)
	}
	link, err := fdbased.Open(strconv.Itoa(fd), mtu, 0)
	if err != nil {
		log.Fatal(err)
	}
	defer link.Close()

	handler := &tunnel{
		relay:    &net.UnixAddr{Name: "@" + os.Args[2], Net: "unix"},
		dns:      newNameTable(),
		slots:    make(chan struct{}, 240),
		dnsSlots: make(chan struct{}, 96),
	}
	if _, err := core.CreateStack(&core.Config{LinkEndpoint: link, TransportHandler: handler}); err != nil {
		log.Fatal(err)
	}
	fmt.Println("READY")
	select {}
}

func receiveTun(path string) (int, error) {
	listener, err := net.ListenUnix("unix", &net.UnixAddr{Name: path, Net: "unix"})
	if err != nil {
		return -1, err
	}
	defer listener.Close()
	listener.SetDeadline(time.Now().Add(12 * time.Second))
	conn, err := listener.AcceptUnix()
	if err != nil {
		return -1, err
	}
	defer conn.Close()
	conn.SetReadDeadline(time.Now().Add(3 * time.Second))
	payload := make([]byte, 1)
	control := make([]byte, unix.CmsgSpace(4))
	_, length, flags, _, err := conn.ReadMsgUnix(payload, control)
	if err != nil {
		return -1, err
	}
	messages, err := unix.ParseSocketControlMessage(control[:length])
	if err != nil {
		return -1, err
	}
	var files []int
	for _, message := range messages {
		fds, err := unix.ParseUnixRights(&message)
		if err == nil {
			files = append(files, fds...)
		}
	}
	if payload[0] != 1 || flags&unix.MSG_CTRUNC != 0 || len(files) != 1 {
		for _, file := range files {
			unix.Close(file)
		}
		return -1, errors.New("invalid TUN descriptor")
	}
	unix.CloseOnExec(files[0])
	return files[0], nil
}

func (t *tunnel) HandleTCP(conn adapter.TCPConn) {
	id := conn.ID()
	switch id.LocalPort {
	case 53:
		t.handleDNS(conn, t.answerTCP)
		return
	case 853:
		conn.Close()
		return
	}
	select {
	case t.slots <- struct{}{}:
		go func() {
			defer func() { <-t.slots }()
			t.forward(conn)
		}()
	default:
		conn.Close()
	}
}

func (t *tunnel) forward(conn adapter.TCPConn) {
	defer conn.Close()
	id := conn.ID()
	sourceIP := id.RemoteAddress.String()
	destIP := id.LocalAddress.String()
	host := t.dns.lookup(destIP)
	if host == "" && reservedAddress(destIP) {
		return
	}
	peer, err := net.DialUnix("unix", nil, t.relay)
	if err != nil {
		return
	}
	defer peer.Close()
	peer.SetDeadline(time.Now().Add(90 * time.Second))
	if _, err = fmt.Fprintf(peer, "%s\t%d\t%s\t%d\t%s\n",
		sourceIP, id.RemotePort, destIP, id.LocalPort, host); err != nil {
		return
	}
	var reply [1]byte
	if _, err = io.ReadFull(peer, reply[:]); err != nil || reply[0] != 1 {
		return
	}
	peer.SetDeadline(time.Time{})

	relayStreams(conn, peer)
}

type halfCloseConn interface {
	net.Conn
	CloseWrite() error
}

func relayStreams(client net.Conn, peer halfCloseConn) {
	upstreamDone := make(chan struct{})
	go func() {
		defer close(upstreamDone)
		if _, err := io.Copy(peer, client); err != nil {
			peer.Close()
		} else {
			peer.CloseWrite()
		}
	}()
	io.Copy(client, peer)

	// Once the relay has ended its response there is no remote socket left
	// to accept writes. Closing both sides wakes the other copy immediately.
	client.Close()
	peer.Close()
	<-upstreamDone
}

func (t *tunnel) handleDNS(conn net.Conn, serve func(net.Conn)) {
	select {
	case t.dnsSlots <- struct{}{}:
		go func() {
			defer func() { <-t.dnsSlots }()
			defer conn.Close()
			serve(conn)
		}()
	default:
		conn.Close()
	}
}

func (t *tunnel) HandleUDP(conn adapter.UDPConn) {
	if conn.ID().LocalPort != 53 {
		conn.Close()
		return
	}
	t.handleDNS(conn, t.answerUDP)
}

func (t *tunnel) answerUDP(conn net.Conn) {
	buf := make([]byte, 4096)
	for {
		conn.SetDeadline(time.Now().Add(6 * time.Second))
		n, err := conn.Read(buf)
		if err != nil {
			return
		}
		reply := t.dns.answer(buf[:n])
		if len(reply) > 0 {
			if _, err := conn.Write(reply); err != nil {
				return
			}
		}
	}
}

func (t *tunnel) answerTCP(conn net.Conn) {
	buf := make([]byte, 4098)
	for {
		conn.SetDeadline(time.Now().Add(6 * time.Second))
		if _, err := io.ReadFull(conn, buf[:2]); err != nil {
			return
		}
		size := int(binary.BigEndian.Uint16(buf[:2]))
		if size < 12 || size > 4096 {
			return
		}
		if _, err := io.ReadFull(conn, buf[2:2+size]); err != nil {
			return
		}
		reply := t.dns.answer(buf[2 : 2+size])
		if len(reply) == 0 {
			return
		}
		binary.BigEndian.PutUint16(buf[:2], uint16(len(reply)))
		copy(buf[2:], reply)
		if _, err := conn.Write(buf[:2+len(reply)]); err != nil {
			return
		}
	}
}
