package main

import (
	"errors"
	"fmt"
	"log/slog"
	"net"
	"net/netip"

	"github.com/helix-bedrock/nethernet"
	"github.com/pion/ice/v4"
	"github.com/pion/webrtc/v4"
)

const (
	defaultICEMin = 19210
	defaultICEMax = 19273
)

type iceConfig struct {
	local, public        string
	min, max, publicPort int
}

func (c iceConfig) configure(listener *nethernet.ListenConfig) (ice.UDPMux, error) {
	if c.min < 1 || c.max > 65535 || c.min > c.max {
		return nil, errors.New("invalid frontend ICE UDP range, expected 1 <= min <= max <= 65535")
	}
	if c.publicPort < 0 || c.publicPort > 65535 || (c.publicPort != 0 && (c.min != c.max || c.public == "")) {
		return nil, errors.New("ice-public-port requires a single local UDP port and ice-public-address")
	}
	settings := rtcSettings()
	var local netip.Addr
	if c.local != "" {
		ip, err := netip.ParseAddr(c.local)
		if err != nil || !ip.Is4() || (!ip.IsGlobalUnicast() && !ip.IsLoopback()) {
			return nil, errors.New("local-ip must be a specific local IPv4 address")
		}
		local = ip
		settings.SetIPFilter(func(candidate net.IP) bool {
			return candidate.IsLoopback() || candidate.Equal(net.IP(local.AsSlice()))
		})
	}
	if c.public != "" {
		public, err := netip.ParseAddr(c.public)
		if err != nil || !public.Is4() || !public.IsGlobalUnicast() {
			return nil, errors.New("ice-public-address must be a unicast IPv4 address")
		}
		if c.publicPort == 0 {
			c.publicPort = c.min
		}
		listener.PortMappings = []nethernet.PortMapping{{
			LocalIP: local, PublicIP: public, Min: uint16(c.min), Max: uint16(c.max),
			Offset: int32(c.publicPort - c.min),
		}}
	}

	var mux ice.UDPMux
	if c.min == c.max {
		options := []ice.UDPMuxFromPortOption{ice.UDPMuxFromPortWithNetworks(ice.NetworkTypeUDP4)}
		if local.IsValid() {
			options = append(options, ice.UDPMuxFromPortWithIPFilter(func(ip net.IP) bool {
				return ip.Equal(net.IP(local.AsSlice()))
			}))
			if local.IsLoopback() {
				options = append(options, ice.UDPMuxFromPortWithLoopback())
			}
		}
		shared, err := ice.NewMultiUDPMuxFromPort(c.min, options...)
		if err != nil {
			return nil, fmt.Errorf("bind frontend ICE UDP port %d: %w", c.min, err)
		}
		if len(shared.GetListenAddresses()) == 0 {
			shared.Close()
			return nil, fmt.Errorf("no local IPv4 interface matches local-ip %q", c.local)
		}
		mux = shared
		settings.SetICEUDPMux(mux)
	} else if err := settings.SetEphemeralUDPPortRange(uint16(c.min), uint16(c.max)); err != nil {
		return nil, err
	}
	listener.API = webrtc.NewAPI(webrtc.WithSettingEngine(settings))
	slog.Info("NetherNet frontend ICE", "local", c.local, "min", c.min, "max", c.max,
		"mux", mux != nil, "publicAddress", c.public, "publicPortStart", c.publicPort)
	return mux, nil
}
