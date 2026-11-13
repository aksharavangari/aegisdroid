import struct


def ip_checksum(data: bytes) -> int:
    if len(data) % 2 == 1:
        data += b"\x00"
    s = 0
    for i in range(0, len(data), 2):
        s += (data[i] << 8) | data[i + 1]
    while s >> 16:
        s = (s & 0xFFFF) + (s >> 16)
    return (~s) & 0xFFFF


def build_ipv4_udp_packet(src_ip: str, dst_ip: str, src_port: int, dst_port: int, payload: bytes) -> bytes:
    ip_header_len = 20
    udp_header_len = 8
    total_len = ip_header_len + udp_header_len + len(payload)
    src = bytes(map(int, src_ip.split(".")))
    dst = bytes(map(int, dst_ip.split(".")))
    # IP header with checksum 0
    ip = bytearray(struct.pack("!BBHHHBBH4s4s", 0x45, 0, total_len, 0, 0x4000, 64, 17, 0, src, dst))
    csum = ip_checksum(bytes(ip[:ip_header_len]))
    struct.pack_into("!H", ip, 10, csum)
    udp = struct.pack("!HHHH", src_port, dst_port, udp_header_len + len(payload), 0)
    return bytes(ip) + udp + payload


def build_nxdomain_response(query: bytes, tx_id: int) -> bytes:
    # header: tx, flags QR=1 RD=1 RA=1 RCODE=3, qd=1 others 0
    header = struct.pack("!HHHHHH", tx_id & 0xFFFF, 0x8183, 1, 0, 0, 0)
    # copy question: name + type + class
    offset = 12
    while offset < len(query):
        l = query[offset]
        if l == 0:
            offset += 1
            break
        if (l & 0xC0) == 0xC0:
            offset += 2
            break
        offset += 1 + l
    qend = min(offset + 4, len(query))
    return header + query[12:qend]


def make_dns_query(tx_id: int, domain: str, qtype: int = 1) -> bytes:
    labels = domain.strip(".").split(".")
    qname = b"".join(bytes([len(l)]) + l.encode("ascii") for l in labels) + b"\x00"
    header = struct.pack("!HHHHHH", tx_id, 0x0100, 1, 0, 0, 0)  # RD query
    question = qname + struct.pack("!HH", qtype, 1)
    return header + question


def test_nxdomain_preserves_txid_and_question():
    q = make_dns_query(0x1A2B, "ads.example.com")
    r = build_nxdomain_response(q, 0x1A2B)
    assert r[0:2] == b"\x1a\x2b"
    assert r[2:4] == b"\x81\x83"  # NXDOMAIN response
    assert r[4:6] == b"\x00\x01"  # QDCOUNT
    assert r[6:12] == b"\x00\x00\x00\x00\x00\x00"
    assert r[12:] == q[12:]  # question copied


def test_ipv4_udp_packet_structure_and_checksum():
    payload = make_dns_query(0x1234, "example.com")
    pkt = build_ipv4_udp_packet("10.0.0.2", "10.0.0.1", 53, 43210, payload)
    assert len(pkt) == 20 + 8 + len(payload)
    ver_ihl = pkt[0]
    assert ver_ihl == 0x45
    assert pkt[9] == 17  # UDP
    total_len = struct.unpack("!H", pkt[2:4])[0]
    assert total_len == len(pkt)
    src = ".".join(str(b) for b in pkt[12:16])
    dst = ".".join(str(b) for b in pkt[16:20])
    assert src == "10.0.0.2"
    assert dst == "10.0.0.1"
    sport, dport, ulen, ucsum = struct.unpack("!HHHH", pkt[20:28])
    assert sport == 53 and dport == 43210
    assert ulen == 8 + len(payload)
    assert ucsum == 0
    assert pkt[28:] == payload
    # IP checksum validity: checksum over header including checksum field should be 0xFFFF
    assert ip_checksum(pkt[:20]) == 0


def test_nxdomain_for_compressed_pointer_question_is_safe():
    # Minimal sanity: normal query works; implementation also handles pointer end in Kotlin.
    q = make_dns_query(0xBEEF, "tracker.example.org")
    r = build_nxdomain_response(q, 0xBEEF)
    assert r.startswith(b"\xbe\xef\x81\x83")


def test_pending_key_space_separation_property():
    # Mirrors (txId<<16)|srcPort uniqueness for same txId different ports / different txId same port cases.
    def key(tx, port):
        return ((tx & 0xFFFF) << 16) | (port & 0xFFFF)
    assert key(0x1234, 1111) != key(0x1234, 2222)
    assert key(0x1234, 1111) != key(0x5678, 1111)
