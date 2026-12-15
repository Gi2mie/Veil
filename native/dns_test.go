package main

import (
	"encoding/binary"
	"io"
	"net"
	"net/netip"
	"strings"
	"testing"
	"time"

	"golang.org/x/net/dns/dnsmessage"
)

func TestFakeDNSAnswersMapBackToHostname(t *testing.T) {
	table := newNameTable()
	query := dnsmessage.Message{
		Header: dnsmessage.Header{ID: 42, RecursionDesired: true},
		Questions: []dnsmessage.Question{{
			Name:  dnsmessage.MustNewName("WWW.Example.org."),
			Class: dnsmessage.ClassINET,
		}},
	}
	for _, queryType := range []dnsmessage.Type{dnsmessage.TypeA, dnsmessage.TypeAAAA} {
		query.Questions[0].Type = queryType
		packet, err := query.Pack()
		if err != nil {
			t.Fatal(err)
		}
		var response dnsmessage.Message
		if err := response.Unpack(table.answer(packet)); err != nil {
			t.Fatal(err)
		}
		if response.ID != 42 || !response.Response || len(response.Answers) != 1 {
			t.Fatalf("unexpected DNS answer: %+v", response)
		}
		var addr netip.Addr
		switch record := response.Answers[0].Body.(type) {
		case *dnsmessage.AResource:
			addr = netip.AddrFrom4(record.A)
		case *dnsmessage.AAAAResource:
			addr = netip.AddrFrom16(record.AAAA)
		default:
			t.Fatal("address record expected")
		}
		if !reservedAddress(addr.String()) || table.lookup(addr.String()) != "www.example.org" {
			t.Fatalf("cannot map %s back to the original host", addr)
		}
	}
}

func TestHttpsRecordDoesNotRevealAnAlternateEndpoint(t *testing.T) {
	table := newNameTable()
	query := dnsmessage.Message{
		Header: dnsmessage.Header{ID: 42},
		Questions: []dnsmessage.Question{{
			Name:  dnsmessage.MustNewName("example.org."),
			Type:  dnsmessage.Type(65),
			Class: dnsmessage.ClassINET,
		}},
	}
	packet, err := query.Pack()
	if err != nil {
		t.Fatal(err)
	}
	var response dnsmessage.Message
	if err := response.Unpack(table.answer(packet)); err != nil {
		t.Fatal(err)
	}
	if response.RCode != dnsmessage.RCodeSuccess || len(response.Answers) != 0 {
		t.Fatalf("expected a successful response without address hints: %+v", response)
	}
}

func TestInvalidDNSMessagesDoNotAllocateNames(t *testing.T) {
	table := newNameTable()
	q := dnsmessage.Question{Name: dnsmessage.MustNewName("a.example.org."), Type: dnsmessage.TypeA, Class: dnsmessage.ClassINET}
	for _, req := range []dnsmessage.Message{
		{},
		{Header: dnsmessage.Header{Response: true}, Questions: []dnsmessage.Question{q}},
		{Questions: []dnsmessage.Question{q, q}},
	} {
		packet, err := req.Pack()
		if err != nil {
			t.Fatal(err)
		}
		if table.answer(packet) != nil {
			t.Fatal("unexpected response")
		}
	}
	if table.answer([]byte{0, 1}) != nil || len(table.names) != 0 {
		t.Fatal("invalid query added a name")
	}
}

func TestInvalidHostBoundaries(t *testing.T) {
	for _, name := range []string{"", "a..b", "-a.org", "a-.org", "a b.org", strings.Repeat("a", 64) + ".org"} {
		if validHost(name) {
			t.Fatalf("accepted invalid host %s", name)
		}
	}
	if !validHost(strings.Repeat("a", 63) + ".org") {
		t.Fatal("rejected a 63-byte label")
	}
}

func TestDNSStableMappingAndReservedRanges(t *testing.T) {
	table := newNameTable()
	table.startV4 = (1 << 17) - 2
	first, _ := table.addresses("a.org")
	next, _ := table.addresses("b.org")
	again, _ := table.addresses("a.org")
	if first != again || first.v4 == next.v4 || first.v6 == next.v6 {
		t.Fatal("address mapping changed or collided")
	}
	if !reservedAddress("::ffff:198.18.0.1") || !reservedAddress("198.19.255.255") ||
		reservedAddress("198.20.0.0") || reservedAddress("example.org") {
		t.Fatal("reserved range check failed")
	}
}

func TestDNSOverTCPHandlesSplitAndRepeatedFrames(t *testing.T) {
	client, server := net.Pipe()
	defer client.Close()
	client.SetDeadline(time.Now().Add(3 * time.Second))
	stack := &tunnel{dns: newNameTable()}
	go func() {
		defer server.Close()
		stack.answerTCP(server)
	}()
	for id := uint16(1); id <= 2; id++ {
		q := dnsmessage.Message{Header: dnsmessage.Header{ID: id}, Questions: []dnsmessage.Question{{
			Name: dnsmessage.MustNewName("a.example.org."), Type: dnsmessage.TypeA, Class: dnsmessage.ClassINET,
		}}}
		packet, err := q.Pack()
		if err != nil {
			t.Fatal(err)
		}
		var size [2]byte
		binary.BigEndian.PutUint16(size[:], uint16(len(packet)))
		for _, fragment := range [][]byte{size[:1], size[1:], packet[:8], packet[8:]} {
			if _, err := client.Write(fragment); err != nil {
				t.Fatal(err)
			}
		}
		if _, err := io.ReadFull(client, size[:]); err != nil {
			t.Fatal(err)
		}
		reply := make([]byte, binary.BigEndian.Uint16(size[:]))
		if _, err := io.ReadFull(client, reply); err != nil {
			t.Fatal(err)
		}
		var response dnsmessage.Message
		if err := response.Unpack(reply); err != nil || response.ID != id || len(response.Answers) != 1 {
			t.Fatalf("invalid TCP reply %v, %v", response, err)
		}
	}
}

func TestDNSOverTCPRejectsInvalidSizes(t *testing.T) {
	for _, size := range []uint16{0, 11, 4097, 65535} {
		client, server := net.Pipe()
		client.SetDeadline(time.Now().Add(time.Second))
		go func() {
			defer server.Close()
			(&tunnel{dns: newNameTable()}).answerTCP(server)
		}()
		if err := binary.Write(client, binary.BigEndian, size); err != nil {
			t.Fatal(err)
		}
		_, err := client.Read(make([]byte, 1))
		client.Close()
		if err != io.EOF {
			t.Fatalf("expected EOF for %d, got %v", size, err)
		}
	}
}
