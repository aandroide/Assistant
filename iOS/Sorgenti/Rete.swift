import Foundation
import Network

enum Rete {
    /// Da "sito.com" a https://sito.com
    static func indirizzoSito(_ testo: String) -> URL? {
        var t = testo.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.isEmpty || t.contains(" ") { return nil }
        if !t.lowercased().hasPrefix("http://") && !t.lowercased().hasPrefix("https://") { t = "https://" + t }
        guard let u = URL(string: t), let h = u.host, h.contains(".") else { return nil }
        return u
    }

    /// True se chi chiede e su questo dispositivo o nella rete di casa.
    static func locale(_ e: NWEndpoint) -> Bool {
        guard case .hostPort(let host, _) = e else { return false }
        switch host {
        case .ipv4(let a):
            return privato([UInt8](a.rawValue))
        case .ipv6(let a):
            if a.isLoopback || a.isLinkLocal { return true }
            if let v4 = a.asIPv4 { return privato([UInt8](v4.rawValue)) }
            return a.rawValue.first.map { $0 & 0xfe == 0xfc } ?? false
        default:
            return false
        }
    }

    private static func privato(_ b: [UInt8]) -> Bool {
        b[0] == 127 || b[0] == 10 || (b[0] == 192 && b[1] == 168)
            || (b[0] == 172 && (16...31).contains(b[1])) || (b[0] == 169 && b[1] == 254)
    }

    /// Indirizzo IPv4 del Wi-Fi, da scrivere in S4Me quando Kodi e su un altro dispositivo.
    static func indirizzoWifi() -> String? {
        var primo: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&primo) == 0 else { return nil }
        defer { freeifaddrs(primo) }
        var p = primo
        while let i = p {
            defer { p = i.pointee.ifa_next }
            guard let a = i.pointee.ifa_addr, a.pointee.sa_family == UInt8(AF_INET),
                  String(cString: i.pointee.ifa_name) == "en0" else { continue }
            var nome = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if getnameinfo(a, socklen_t(a.pointee.sa_len), &nome, socklen_t(nome.count), nil, 0, NI_NUMERICHOST) == 0 {
                return String(cString: nome)
            }
        }
        return nil
    }
}
