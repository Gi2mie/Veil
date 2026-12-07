package main

import (
	"net/netip"
	"testing"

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
