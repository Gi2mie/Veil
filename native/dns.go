package main

import (
	"encoding/binary"
	"fmt"
	"math/rand/v2"
	"net/netip"
	"strings"
	"sync"

	"golang.org/x/net/dns/dnsmessage"
)

var fakeV4 = netip.MustParsePrefix("198.18.0.0/15")
var fakeV6 = netip.MustParsePrefix("fd74:6f72:726f::/48")

type fakeAddresses struct {
	v4 [4]byte
	v6 [16]byte
}

type nameTable struct {
	mu      sync.Mutex
	names   map[string]fakeAddresses
	hosts   map[string]string
	startV4 uint32
	startV6 uint64
}

func newNameTable() *nameTable {
	return &nameTable{
		names:   make(map[string]fakeAddresses),
		hosts:   make(map[string]string),
		startV4: rand.Uint32N(1 << 17),
		startV6: rand.Uint64(),
	}
}

func reservedAddress(ip string) bool {
	addr, err := netip.ParseAddr(ip)
	return err == nil && (fakeV4.Contains(addr.Unmap()) || fakeV6.Contains(addr))
}

func (d *nameTable) lookup(ip string) string {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.hosts[ip]
}

func (d *nameTable) addresses(name string) (fakeAddresses, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if addr, exists := d.names[name]; exists {
		return addr, nil
	}
	index := len(d.names) + 1
	if index >= 65535 {
		return fakeAddresses{}, fmt.Errorf("DNS table full")
	}
	// Separate the address space of successive VPN sessions so cached
	// addresses from a previous connection are unlikely to name a new site.
	v4ID := (d.startV4 + uint32(index)) & ((1 << 17) - 1)
	v6 := fakeV6.Addr().As16()
	binary.BigEndian.PutUint64(v6[6:14], d.startV6)
	binary.BigEndian.PutUint16(v6[14:16], uint16(index))
	addr := fakeAddresses{v4: [4]byte{198, 18 + byte(v4ID>>16), byte(v4ID >> 8), byte(v4ID)}, v6: v6}
	d.names[name] = addr
	d.hosts[netip.AddrFrom4(addr.v4).String()] = name
	d.hosts[netip.AddrFrom16(addr.v6).String()] = name
	return addr, nil
}

func (d *nameTable) answer(packet []byte) []byte {
	var request dnsmessage.Message
	if request.Unpack(packet) != nil || request.Response || len(request.Questions) != 1 {
		return nil
	}
	q := request.Questions[0]
	reply := dnsmessage.Message{
		Header: dnsmessage.Header{ID: request.ID, Response: true,
			RecursionDesired: request.RecursionDesired, RecursionAvailable: true},
		Questions: request.Questions,
	}
	if q.Class != dnsmessage.ClassINET {
		reply.RCode = dnsmessage.RCodeRefused
	} else if q.Type == dnsmessage.TypeA || q.Type == dnsmessage.TypeAAAA {
		host := strings.ToLower(strings.TrimSuffix(q.Name.String(), "."))
		if !validHost(host) {
			reply.RCode = dnsmessage.RCodeNameError
		} else if addr, err := d.addresses(host); err != nil {
			reply.RCode = dnsmessage.RCodeServerFailure
		} else {
			resource := dnsmessage.Resource{
				Header: dnsmessage.ResourceHeader{Name: q.Name, Type: q.Type, Class: q.Class, TTL: 30},
			}
			if q.Type == dnsmessage.TypeA {
				resource.Body = &dnsmessage.AResource{A: addr.v4}
			} else {
				resource.Body = &dnsmessage.AAAAResource{AAAA: addr.v6}
			}
			reply.Answers = []dnsmessage.Resource{resource}
		}
	}
	packed, _ := reply.Pack()
	return packed
}

func validHost(name string) bool {
	if len(name) < 1 || len(name) > 253 {
		return false
	}
	for _, label := range strings.Split(name, ".") {
		if len(label) == 0 || len(label) > 63 || label[0] == '-' || label[len(label)-1] == '-' {
			return false
		}
		for _, ch := range label {
			if !(ch >= 'a' && ch <= 'z' || ch >= '0' && ch <= '9' || ch == '-') {
				return false
			}
		}
	}
	return true
}
