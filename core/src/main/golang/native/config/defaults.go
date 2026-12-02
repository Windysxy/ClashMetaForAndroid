package config

var (
	defaultBootstrapNameServers = []string{
		"223.5.5.5",
		"119.29.29.29",
	}
	defaultNameServers = []string{
		"https://dns.alidns.com/dns-query",
		"https://doh.pub/dns-query",
	}
	defaultFakeIPFilter = []string{
		// Local, LAN & Captive Portal / NTP (Android, MIUI, Apple)
		"localhost",
		"*.local",
		"*.lan",
		"captive.apple.com",
		"connect.rom.miui.com",
		"connectivitycheck.gstatic.com",
		"connectivitycheck.android.com",
		"clients3.google.com",
		"time.android.com",
		"*.ntp.org",
		"ntp.*.com",
		"time.asia.apple.com",

		// NetEase / 126 Mail
		"126.com",
		"*.126.com",
		"*.126.net",
		"*.127.net",
		"*.163.com",
		"*.163yun.com",
		"*.netease.com",
		"*.yeah.net",
		"*.nease.net",
		"*.icoremail.net",

		// Stun Services
		"+.stun.*.*",
		"+.stun.*.*.*",
		"+.stun.*.*.*.*",
		"+.stun.*.*.*.*.*",

		// Google Voices
		"lens.l.google.com",

		// Nintendo Switch STUN
		"*.n.n.srv.nintendo.net",

		// PlayStation STUN
		"+.stun.playstation.net",

		// XBox
		"xbox.*.*.microsoft.com",
		"*.*.xboxlive.com",

		// Microsoft Captive Portal
		"*.msftncsi.com",
		"*.msftconnecttest.com",

		// Bilibili CDN
		"*.mcdn.bilivideo.cn",

		// Windows Default LAN WorkGroup
		"WORKGROUP",
	}
	defaultFakeIPRange = "28.0.0.0/8"
)
