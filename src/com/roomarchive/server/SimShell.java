package com.roomarchive.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 黑客系统的模拟 shell：只有内存里的假文件系统和预设回显，
 * 不执行任何系统命令、不联网、不读取真实设备。
 */
class SimShell {

    private final String host;
    private final String ip;
    private final Map<String, String> files = new LinkedHashMap<>();
    private final Set<String> dirs = new HashSet<>();
    private String cwd = "/root";
    private final long bootAt = System.currentTimeMillis() - 1000L * 60 * 37;

    SimShell(String host, String ip) {
        this.host = host;
        this.ip = ip;
        dirs.addAll(Arrays.asList("/", "/root", "/root/.ssh", "/etc", "/var", "/var/log",
                "/home", "/home/demo", "/home/demo/.ssh", "/tmp", "/opt", "/usr", "/usr/bin"));
        files.put("/etc/hostname", host + "\n");
        files.put("/etc/passwd", "root:x:0:0:root:/root:/bin/bash\n"
                + "demo:x:1000:1000:demo:/home/demo:/bin/bash\n"
                + "sshd:x:110:65534::/run/sshd:/usr/sbin/nologin\n");
        files.put("/etc/shadow", "root:$6$demo$FAKEHASH................:19000:0:99999:7:::\n"
                + "demo:$6$demo$FAKEHASH................:19000:0:99999:7:::\n");
        files.put("/etc/os-release", "NAME=\"Demo Linux\"\nVERSION=\"12 (simulated)\"\nID=demo\n");
        files.put("/root/notes.txt", "演示笔记（假数据）\n- 目标为虚构主机，不对应任何真实地址\n- 所有输出由本地模板生成\n");
        files.put("/root/.ssh/id_rsa", "-----BEGIN OPENSSH PRIVATE KEY-----\n"
                + "REVNT19LRVkgRkFLRSBOT1QgUkVBTA==\n-----END OPENSSH PRIVATE KEY-----\n");
        files.put("/home/demo/.ssh/authorized_keys", "ssh-rsa AAAADEMOFAKEKEY demo@example\n");
        files.put("/var/log/auth.log", "Jan  1 03:14:07 demo sshd[1042]: Accepted password for demo from 10.0.0.5\n"
                + "Jan  1 03:15:22 demo sudo: demo : TTY=pts/0 ; COMMAND=/bin/ls\n");
        files.put("/tmp/session.tmp", "demo session cache\n");
    }

    /** 该命令是否由模拟 shell 接管 */
    static boolean owns(String c) {
        switch (c) {
            case "ls": case "ll": case "dir": case "pwd": case "cd": case "cat": case "echo":
            case "id": case "uname": case "hostname": case "date": case "uptime":
            case "ps": case "free": case "df": case "ifconfig": case "ip": case "netstat": case "ss":
            case "nmap": case "ssh": case "scp": case "curl": case "wget": case "sudo": case "su":
            case "passwd": case "chmod": case "chown": case "mkdir": case "touch": case "rm":
            case "cp": case "mv": case "find": case "grep": case "head": case "tail": case "wc":
            case "env": case "base64": case "sha256sum": case "which": case "man": case "apt":
                return true;
            default:
                return false;
        }
    }

    /** 返回 null 表示不接管 */
    String run(String line) {
        String[] p = line.trim().split("\\s+");
        if (p.length == 0 || p[0].isEmpty()) return null;
        String c = p[0].toLowerCase(Locale.US);
        if (!owns(c)) return null;
        List<String> a = new ArrayList<>(Arrays.asList(p).subList(1, p.length));
        switch (c) {
            case "pwd": return cwd + "\n";
            case "whoami": return "root\n";
            case "id": return "uid=0(root) gid=0(root) groups=0(root)\n";
            case "hostname": return host + "\n";
            case "date": return new java.text.SimpleDateFormat("EEE MMM d HH:mm:ss z yyyy", Locale.US)
                    .format(new java.util.Date()) + "\n";
            case "uptime": {
                long m = (System.currentTimeMillis() - bootAt) / 60000;
                return String.format(Locale.US, " %02d:%02d:%02d up %d min, 1 user, load average: 0.08, 0.12, 0.09\n",
                        (m / 60) % 24, m % 60, (System.currentTimeMillis() / 1000) % 60, m);
            }
            case "env":
                return "USER=root\nHOME=/root\nSHELL=/bin/bash\nHOSTNAME=" + host + "\nPWD=" + cwd
                        + "\nTERM=xterm-256color\n";
            case "which":
                return a.isEmpty() ? "which: 缺少参数\n" : "/usr/bin/" + a.get(0) + "\n";
            case "man":
                return a.isEmpty() ? "你要看哪个命令？\n" : "（模拟环境）" + a.get(0) + " 的手册页未安装，试试 help\n";
            case "apt":
                return "E: 演示环境为只读，无法安装软件包（模拟）\n";

            case "ls": case "ll": case "dir": {
                boolean all = a.contains("-a") || a.contains("-la") || a.contains("-al");
                String path = null;
                for (String x : a) if (!x.startsWith("-")) path = x;
                String dir = path == null ? cwd : resolve(path);
                if (files.containsKey(dir)) return base(dir) + "\n";
                if (!dirs.contains(dir)) return "ls: cannot access '" + (path == null ? dir : path) + "': No such file or directory\n";
                List<String> names = new ArrayList<>();
                String prefix = dir.equals("/") ? "/" : dir + "/";
                for (String d : dirs) {
                    if (!d.equals(dir) && d.startsWith(prefix) && d.indexOf('/', prefix.length()) < 0) {
                        names.add(base(d) + "/");
                    }
                }
                for (String f : files.keySet()) {
                    if (!f.startsWith(prefix)) continue;
                    String rest = f.substring(prefix.length());
                    if (rest.contains("/")) continue;
                    names.add(rest);
                }
                if (!all) names.removeIf(n -> n.startsWith("."));
                java.util.Collections.sort(names);
                if (names.isEmpty()) return "";
                StringBuilder sb = new StringBuilder();
                for (String n : names) sb.append(n).append("  ");
                sb.append('\n');
                return sb.toString();
            }
            case "cd": {
                String target = a.isEmpty() ? "/root" : a.get(0);
                String d = resolve(target);
                if (dirs.contains(d)) { cwd = d.equals("/") ? "/" : d; return ""; }
                if (files.containsKey(d)) return "cd: " + target + ": Not a directory\n";
                return "cd: " + target + ": No such file or directory\n";
            }
            case "cat": {
                if (a.isEmpty()) return "cat: 缺少文件名\n";
                StringBuilder sb = new StringBuilder();
                for (String f : a) {
                    String path = resolve(f);
                    if (files.containsKey(path)) sb.append(files.get(path));
                    else sb.append("cat: ").append(f).append(": No such file or directory\n");
                }
                return sb.toString();
            }
            case "head": case "tail": {
                int n = 10;
                List<String> fs = new ArrayList<>();
                for (int i = 0; i < a.size(); i++) {
                    String x = a.get(i);
                    if (x.equals("-n") && i + 1 < a.size()) { try { n = Integer.parseInt(a.get(++i)); } catch (Exception ignored) {} }
                    else if (x.startsWith("-") && x.length() > 1) { try { n = Integer.parseInt(x.substring(1)); } catch (Exception ignored) {} }
                    else fs.add(x);
                }
                if (fs.isEmpty()) return c + ": 缺少文件名\n";
                String path = resolve(fs.get(0));
                if (!files.containsKey(path)) return c + ": " + fs.get(0) + ": No such file or directory\n";
                String[] lines = files.get(path).split("\n", -1);
                StringBuilder sb = new StringBuilder();
                int from = c.equals("head") ? 0 : Math.max(0, lines.length - n);
                int to = c.equals("head") ? Math.min(n, lines.length) : lines.length;
                for (int i = from; i < to; i++) sb.append(lines[i]).append('\n');
                return sb.toString();
            }
            case "wc": {
                if (a.isEmpty()) return "wc: 缺少文件名\n";
                String path = resolve(a.get(a.size() - 1));
                if (!files.containsKey(path)) return "wc: " + a.get(a.size() - 1) + ": No such file or directory\n";
                String[] lines = files.get(path).split("\n", -1);
                int chars = files.get(path).length();
                return String.format(Locale.US, "%4d %4d %4d %s\n", lines.length, files.get(path).split("\\s+").length, chars, a.get(a.size() - 1));
            }
            case "echo": {
                if (a.contains(">")) {
                    int i = a.indexOf(">");
                    if (i + 1 >= a.size()) return "bash: 语法错误：缺少重定向目标\n";
                    String target = resolve(a.get(i + 1));
                    StringBuilder v = new StringBuilder();
                    for (int k = 0; k < i; k++) { if (k > 0) v.append(' '); v.append(a.get(k)); }
                    if (files.containsKey(target)) { files.put(target, v + "\n"); return ""; }
                    return "bash: " + a.get(i + 1) + ": Permission denied（模拟只读目录）\n";
                }
                StringBuilder sb = new StringBuilder();
                for (String x : a) sb.append(x).append(' ');
                return sb.toString().trim() + "\n";
            }
            case "ps": {
                return "USER       PID %CPU %MEM    VSZ   RSS TTY      STAT START   TIME COMMAND\n"
                        + "root         1  0.0  0.1  22564  9100 ?        Ss   03:10   0:01 /sbin/init\n"
                        + "root       412  0.1  0.3  61208 24120 ?        S    03:11   0:04 /usr/sbin/sshd -D\n"
                        + "demo       905  0.0  0.2  18320 15600 pts/0    Ss   03:14   0:00 -bash\n"
                        + "demo      1042  0.0  0.1  12100  8400 pts/0    R+   03:41   0:00 ps aux\n";
            }
            case "free":
                return "              total        used        free      shared  buff/cache   available\n"
                        + "Mem:        1937484      412880      903244        9120      621360     1473120\n"
                        + "Swap:       1048572           0     1048572\n";
            case "df":
                return "Filesystem      Size  Used Avail Use% Mounted on\n"
                        + "/dev/root        28G  9.4G   17G  36% /\n"
                        + "tmpfs           950M  1.2M  949M   1% /tmp\n"
                        + "/dev/sdb1       128G   62G   60G  51% /data\n";
            case "ifconfig": case "ip": {
                if (c.equals("ip") && (a.isEmpty() || !a.get(0).equals("a"))) {
                    return "用法: ip a（模拟）\n";
                }
                return "eth0: flags=4163<UP,BROADCAST,RUNNING,MULTICAST>  mtu 1500\n"
                        + "        inet " + ip + "  netmask 255.255.255.0  broadcast " + ip.substring(0, ip.lastIndexOf('.')) + ".255\n"
                        + "        inet6 fe80::1c2b:3dff:fe4a:9e10  prefixlen 64  scopeid 0x20<link>\n"
                        + "        ether 1c:2b:3d:4a:9e:10  txqueuelen 1000  (Ethernet)\n"
                        + "lo: flags=73<UP,LOOPBACK,RUNNING>  mtu 65536\n"
                        + "        inet 127.0.0.1  netmask 255.0.0.0\n";
            }
            case "netstat": case "ss":
                return "Proto Recv-Q Send-Q Local Address           Foreign Address         State\n"
                        + "tcp        0      0 0.0.0.0:22              0.0.0.0:*               LISTEN\n"
                        + "tcp        0      0 0.0.0.0:80              0.0.0.0:*               LISTEN\n"
                        + "tcp        0      0 0.0.0.0:443             0.0.0.0:*               LISTEN\n"
                        + "tcp        0      0 127.0.0.1:8080          0.0.0.0:*               LISTEN\n"
                        + "tcp        0    164 " + ip + ":22        10.0.0.5:51422          ESTABLISHED\n";
            case "nmap": {
                String target = a.isEmpty() ? ip : a.get(a.size() - 1);
                return "Starting Nmap 7.94 ( simulated )\n"
                        + "Nmap scan report for " + target + "\n"
                        + "PORT     STATE    SERVICE\n"
                        + "22/tcp   open     ssh\n80/tcp   open     http\n443/tcp  open     https\n"
                        + "3306/tcp filtered mysql\n8080/tcp open     http-proxy\n"
                        + "Nmap done: 1 IP address (1 host up) scanned in 2.41 seconds（本地模拟，不发包）\n";
            }
            case "ssh": {
                String target = a.isEmpty() ? host : a.get(0);
                return "ssh: connect to host " + target + " port 22: Connection timed out\n"
                        + "（模拟：不会建立任何真实连接）\n";
            }
            case "scp": return "scp: 连接超时（模拟，不会复制任何文件）\n";
            case "curl": case "wget": {
                String url = null;
                for (String x : a) if (x.startsWith("http")) url = x;
                if (url == null) return "用法: " + c + " <url>（模拟，不会发起请求）\n";
                return "（模拟）正在连接 " + url + " …\nHTTP/1.1 200 OK\nContent-Type: text/plain\nContent-Length: 24\n\nthis is demo data\n";
            }
            case "sudo":
                if (a.isEmpty()) return "用法: sudo <命令>\n";
                if (a.get(0).equals("su") || a.get(0).equals("-i")) {
                    return "已获得 root（模拟身份，与手机真实权限无关）\n";
                }
                return "（模拟）以 root 身份执行 " + String.join(" ", a) + " … 完成\n";
            case "su": return "Password: \n已切换到 root（模拟）\n";
            case "passwd": return "passwd: 演示环境，密码不可修改（模拟）\n";
            case "chmod": case "chown": return "（模拟）" + c + " 已应用到演示文件，实际未改动任何内容\n";
            case "mkdir": {
                if (a.isEmpty()) return "mkdir: 缺少目录名\n";
                String d = resolve(a.get(a.size() - 1));
                if (dirs.add(d)) return "";
                return "mkdir: cannot create directory '" + a.get(a.size() - 1) + "': File exists\n";
            }
            case "touch": {
                if (a.isEmpty()) return "touch: 缺少文件名\n";
                String f = resolve(a.get(0));
                if (dirs.contains(f)) return "touch: " + a.get(0) + ": Is a directory\n";
                files.putIfAbsent(f, "");
                return "";
            }
            case "rm": {
                if (a.isEmpty()) return "rm: 缺少文件名\n";
                boolean force = a.contains("-rf") || a.contains("-fr") || a.contains("-f");
                String f = resolve(a.get(a.size() - 1));
                if (files.remove(f) != null || dirs.remove(f)) return "";
                return force ? "" : "rm: cannot remove '" + a.get(a.size() - 1) + "': No such file or directory\n";
            }
            case "cp": case "mv": {
                if (a.size() < 2) return c + ": 缺少参数\n";
                String from = resolve(a.get(0)), to = resolve(a.get(1));
                if (!files.containsKey(from)) return c + ": " + a.get(0) + ": No such file or directory\n";
                if (dirs.contains(to)) to = to + "/" + base(from);
                files.put(to, files.get(from));
                if (c.equals("mv")) files.remove(from);
                return "";
            }
            case "find": {
                String start = cwd;
                for (String x : a) if (!x.startsWith("-")) { start = resolve(x); break; }
                if (!dirs.contains(start)) return "find: '" + start + "': No such file or directory\n";
                StringBuilder sb = new StringBuilder(start.equals("/") ? "/\n" : start + "\n");
                for (String d : dirs) if (!d.equals(start) && d.startsWith(start.equals("/") ? "/" : start + "/")) sb.append(d).append('\n');
                for (String f : files.keySet()) if (f.startsWith(start.equals("/") ? "/" : start + "/")) sb.append(f).append('\n');
                return sb.toString();
            }
            case "grep": {
                if (a.size() < 2) return "用法: grep 关键词 文件\n";
                String kw = a.get(a.size() - 2), path = resolve(a.get(a.size() - 1));
                if (!files.containsKey(path)) return "grep: " + a.get(a.size() - 1) + ": No such file or directory\n";
                StringBuilder sb = new StringBuilder();
                for (String ln : files.get(path).split("\n")) if (ln.contains(kw)) sb.append(ln).append('\n');
                return sb.toString();
            }
            case "base64": {
                if (a.isEmpty()) return "base64: 缺少文件名\n";
                String path = resolve(a.get(0));
                if (!files.containsKey(path)) return "base64: " + a.get(0) + ": No such file or directory\n";
                return android.util.Base64.encodeToString(files.get(path).getBytes(), android.util.Base64.NO_WRAP) + "\n";
            }
            case "sha256sum": {
                if (a.isEmpty()) return "sha256sum: 缺少文件名\n";
                String path = resolve(a.get(0));
                if (!files.containsKey(path)) return "sha256sum: " + a.get(0) + ": No such file or directory\n";
                try {
                    java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                    byte[] h = md.digest(files.get(path).getBytes("UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    for (byte x : h) sb.append(String.format(Locale.US, "%02x", x));
                    return sb + "  " + a.get(0) + "\n";
                } catch (Exception e) { return "sha256sum: 计算失败\n"; }
            }
            case "uname": {
                if (a.contains("-a")) return "Linux " + host + " 5.10.0-demo #1 SMP aarch64 GNU/Linux\n";
                return "Linux\n";
            }
            default:
                return null;
        }
    }

    private String resolve(String path) {
        if (path == null || path.isEmpty()) return cwd;
        if (path.equals("~")) return "/root";
        if (!path.startsWith("/")) path = (cwd.equals("/") ? "/" : cwd + "/") + path;
        String[] parts = path.split("/");
        java.util.ArrayDeque<String> st = new java.util.ArrayDeque<>();
        for (String x : parts) {
            if (x.isEmpty() || x.equals(".")) continue;
            if (x.equals("..")) { if (!st.isEmpty()) st.removeLast(); }
            else st.addLast(x);
        }
        StringBuilder sb = new StringBuilder();
        for (String x : st) sb.append('/').append(x);
        return sb.length() == 0 ? "/" : sb.toString();
    }

    private static String base(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }
}
