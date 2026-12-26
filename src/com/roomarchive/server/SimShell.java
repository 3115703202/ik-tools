package com.roomarchive.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 黑客系统的模拟 shell：只有内存里的假文件系统和预设回显，
 * 不执行任何系统命令、不联网、不读取真实设备。
 */
class SimShell {

    /** 5.5.47 新增的模拟命令；全部只返回本地伪造回显，不执行真实操作。 */
    private static final Set<String> EXTRA = new LinkedHashSet<>(Arrays.asList(
            "arch", "nproc", "lscpu", "lsblk", "lsusb", "lspci", "stat", "file", "du", "tree",
            "readlink", "realpath", "basename", "dirname", "md5sum", "sha1sum", "cksum",
            "xxd", "hexdump", "strings", "sort", "uniq", "cut", "tr", "sed", "awk", "diff",
            "tar", "gzip", "gunzip", "zip", "unzip", "route", "arp", "traceroute", "dig",
            "nslookup", "host", "whois", "nc", "iptables", "ufw", "w", "who", "users",
            "last", "lastlog", "groups", "top", "kill", "pkill", "systemctl", "service",
            "journalctl", "dmesg", "crontab", "openssl", "gpg", "hashcat", "john", "hydra",
            "sqlmap", "nikto", "msfconsole", "searchsploit", "getcap", "findmnt", "mount",
            "chattr", "lsattr", "ssh-keygen"));

    /** Tab 补全用：老命令也在这里登记，新增命令按 EXTRA 的固定顺序匹配。 */
    private static final String[] CORE = {
            "ls", "ll", "dir", "pwd", "cd", "cat", "echo", "id", "uname", "hostname", "date",
            "uptime", "ps", "free", "df", "ifconfig", "ip", "netstat", "ss", "nmap", "ssh",
            "scp", "curl", "wget", "sudo", "su", "passwd", "chmod", "chown", "mkdir", "touch",
            "rm", "cp", "mv", "find", "grep", "head", "tail", "wc", "env", "base64", "sha256sum",
            "which", "man", "apt"
    };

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
                "/home", "/home/demo", "/home/demo/.ssh", "/tmp", "/opt", "/usr", "/usr/bin",
                "/opt/lab", "/etc/ssh", "/var/spool"));
        files.put("/etc/hostname", host + "\n");
        files.put("/etc/passwd", "root:x:0:0:root:/root:/bin/bash\n"
                + "demo:x:1000:1000:demo:/home/demo:/bin/bash\n"
                + "sshd:x:110:65534::/run/sshd:/usr/sbin/nologin\n");
        files.put("/etc/shadow", "root:$6$demo$FAKEHASH................:19000:0:99999:7:::\n"
                + "demo:$6$demo$FAKEHASH................:19000:0:99999:7:::\n");
        files.put("/etc/os-release", "NAME=\"Demo Linux\"\nVERSION=\"12 (simulated)\"\nID=demo\n");
        files.put("/root/notes.txt", I18n.t("演示笔记（假数据）\n- 目标为虚构主机，不对应任何真实地址\n- 所有输出由本地模板生成\n"));
        files.put("/root/.ssh/id_rsa", "-----BEGIN OPENSSH PRIVATE KEY-----\n"
                + "REVNT19LRVkgRkFLRSBOT1QgUkVBTA==\n-----END OPENSSH PRIVATE KEY-----\n");
        files.put("/home/demo/.ssh/authorized_keys", "ssh-rsa AAAADEMOFAKEKEY demo@example\n");
        files.put("/var/log/auth.log", "Jan  1 03:14:07 demo sshd[1042]: Accepted password for demo from 10.0.0.5\n"
                + "Jan  1 03:15:22 demo sudo: demo : TTY=pts/0 ; COMMAND=/bin/ls\n");
        files.put("/tmp/session.tmp", "demo session cache\n");
        files.put("/etc/hosts", "127.0.0.1 localhost\n"
                + ip + " " + host + ".demo.local\n"
                + "10.0.0.5 gateway.demo.local\n");
        files.put("/etc/resolv.conf", "nameserver 10.0.0.1\nsearch demo.local\n");
        files.put("/etc/ssh/sshd_config", "Port 22\nPermitRootLogin yes\nPasswordAuthentication yes\n"
                + "X11Forwarding no\nUsePAM yes\n");
        files.put("/etc/crontab", "SHELL=/bin/bash\n"
                + "*/5 * * * * root /opt/lab/healthcheck.sh\n"
                + "0 3 * * * root /opt/lab/rotate-logs.sh\n");
        files.put("/var/log/syslog", "Jan  1 03:10:01 demo systemd[1]: Started Demo Lab.\n"
                + "Jan  1 03:12:44 demo sshd[812]: Server listening on 0.0.0.0 port 22.\n"
                + "Jan  1 03:14:07 demo sshd[1042]: Accepted password for demo from 10.0.0.5\n"
                + "Jan  1 03:20:19 demo lab-health[1201]: checks=12 failed=0\n");
        files.put("/var/log/secure", "Jan  1 03:14:07 demo sshd[1042]: Accepted password for demo from 10.0.0.5\n"
                + "Jan  1 03:14:09 demo sshd[1042]: pam_unix(sshd:session): session opened for user demo\n");
        files.put("/root/.bash_history", "ls -la\ncat notes.txt\n./recon.sh --passive\n"
                + "ssh demo@10.0.0.5\nexit\n");
        files.put("/home/demo/.bashrc", "export PS1='demo@lab:~$ '\nalias ll='ls -la'\n");
        files.put("/opt/lab/README.md", "# Demo Lab\n\nThis is a fictional lab. No real hosts, credentials or traffic.\n");
        files.put("/opt/lab/healthcheck.sh", "#!/bin/sh\necho \"demo healthcheck ok\"\n");
        files.put("/opt/lab/demo-wordlist.txt", "demo123\nroot123\nadmin\nletmein\n");
        files.put("/opt/lab/targets.json", "{\n  \"targets\": [\n"
                + "    {\"name\": \"HQ-DEMO\", \"ip\": \"10.0.0.5\", \"role\": \"gateway\"},\n"
                + "    {\"name\": \"VAULT-DEMO\", \"ip\": \"10.0.0.8\", \"role\": \"storage\"},\n"
                + "    {\"name\": \"EDGE-DEMO\", \"ip\": \"10.0.0.9\", \"role\": \"proxy\"}\n"
                + "  ]\n}\n");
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
                return EXTRA.contains(c);
        }
    }

    /** 返回以 prefix 开头的一条 shell 命令，供 Tab 补全使用；没有则返回 null。 */
    static String matchShell(String prefix) {
        for (String c : CORE) if (c.startsWith(prefix)) return c;
        for (String c : EXTRA) if (c.startsWith(prefix)) return c;
        return null;
    }

    /** 返回 null 表示不接管 */
    String run(String line) {
        String[] p = line.trim().split("\\s+");
        if (p.length == 0 || p[0].isEmpty()) return null;
        String c = p[0].toLowerCase(Locale.US);
        if (!owns(c)) return null;
        List<String> a = new ArrayList<>(Arrays.asList(p).subList(1, p.length));
        String extra = runExtra(c, a);
        if (extra != null) return extra;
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
                return a.isEmpty() ? I18n.t("which: 缺少参数\n") : "/usr/bin/" + a.get(0) + "\n";
            case "man":
                return a.isEmpty() ? I18n.t("你要看哪个命令？\n") : I18n.t("（模拟环境）") + a.get(0) + I18n.t(" 的手册页未安装，试试 help\n");
            case "apt":
                return I18n.t("E: 演示环境为只读，无法安装软件包（模拟）\n");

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
                if (a.isEmpty()) return I18n.t("cat: 缺少文件名\n");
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
                if (fs.isEmpty()) return c + I18n.t(": 缺少文件名\n");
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
                if (a.isEmpty()) return I18n.t("wc: 缺少文件名\n");
                String path = resolve(a.get(a.size() - 1));
                if (!files.containsKey(path)) return "wc: " + a.get(a.size() - 1) + ": No such file or directory\n";
                String[] lines = files.get(path).split("\n", -1);
                int chars = files.get(path).length();
                return String.format(Locale.US, "%4d %4d %4d %s\n", lines.length, files.get(path).split("\\s+").length, chars, a.get(a.size() - 1));
            }
            case "echo": {
                if (a.contains(">")) {
                    int i = a.indexOf(">");
                    if (i + 1 >= a.size()) return I18n.t("bash: 语法错误：缺少重定向目标\n");
                    String target = resolve(a.get(i + 1));
                    StringBuilder v = new StringBuilder();
                    for (int k = 0; k < i; k++) { if (k > 0) v.append(' '); v.append(a.get(k)); }
                    if (files.containsKey(target)) { files.put(target, v + "\n"); return ""; }
                    return "bash: " + a.get(i + 1) + I18n.t(": Permission denied（模拟只读目录）\n");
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
                if (c.equals("ip") && !a.isEmpty()) {
                    String sub = a.get(0);
                    if (sub.equals("r") || sub.equals("route")) {
                        return "default via 10.0.0.1 dev eth0\n"
                                + "10.0.0.0/24 dev eth0 proto static scope link\n"
                                + "127.0.0.0/8 dev lo scope host\n";
                    }
                    if (!sub.equals("a") && !sub.equals("addr") && !sub.equals("address") && !sub.equals("-a")) {
                        return I18n.t("用法: ip a | ip addr | ip r（模拟）\n");
                    }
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
                        + I18n.t("Nmap done: 1 IP address (1 host up) scanned in 2.41 seconds（本地模拟，不发包）\n");
            }
            case "ssh": {
                String target = a.isEmpty() ? host : a.get(0);
                return "ssh: connect to host " + target + " port 22: Connection timed out\n"
                        + I18n.t("（模拟：不会建立任何真实连接）\n");
            }
            case "scp": return I18n.t("scp: 连接超时（模拟，不会复制任何文件）\n");
            case "curl": case "wget": {
                String url = null;
                for (String x : a) if (x.startsWith("http")) url = x;
                if (url == null) return I18n.t("用法: ") + c + I18n.t(" <url>（模拟，不会发起请求）\n");
                return I18n.t("（模拟）正在连接 ") + url + " …\nHTTP/1.1 200 OK\nContent-Type: text/plain\nContent-Length: 24\n\nthis is demo data\n";
            }
            case "sudo":
                if (a.isEmpty()) return I18n.t("用法: sudo <命令>\n");
                if (a.get(0).equals("su") || a.get(0).equals("-i")) {
                    return I18n.t("已获得 root（模拟身份，与手机真实权限无关）\n");
                }
                return I18n.t("（模拟）以 root 身份执行 ") + String.join(" ", a) + I18n.t(" … 完成\n");
            case "su": return I18n.t("Password: \n已切换到 root（模拟）\n");
            case "passwd": return I18n.t("passwd: 演示环境，密码不可修改（模拟）\n");
            case "chmod": case "chown": return I18n.t("（模拟）") + c + I18n.t(" 已应用到演示文件，实际未改动任何内容\n");
            case "mkdir": {
                if (a.isEmpty()) return I18n.t("mkdir: 缺少目录名\n");
                String d = resolve(a.get(a.size() - 1));
                if (dirs.add(d)) return "";
                return "mkdir: cannot create directory '" + a.get(a.size() - 1) + "': File exists\n";
            }
            case "touch": {
                if (a.isEmpty()) return I18n.t("touch: 缺少文件名\n");
                String f = resolve(a.get(0));
                if (dirs.contains(f)) return "touch: " + a.get(0) + ": Is a directory\n";
                files.putIfAbsent(f, "");
                return "";
            }
            case "rm": {
                if (a.isEmpty()) return I18n.t("rm: 缺少文件名\n");
                boolean force = a.contains("-rf") || a.contains("-fr") || a.contains("-f");
                String f = resolve(a.get(a.size() - 1));
                if (files.remove(f) != null || dirs.remove(f)) return "";
                return force ? "" : "rm: cannot remove '" + a.get(a.size() - 1) + "': No such file or directory\n";
            }
            case "cp": case "mv": {
                if (a.size() < 2) return c + I18n.t(": 缺少参数\n");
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
                if (a.size() < 2) return I18n.t("用法: grep 关键词 文件\n");
                String kw = a.get(a.size() - 2), path = resolve(a.get(a.size() - 1));
                if (!files.containsKey(path)) return "grep: " + a.get(a.size() - 1) + ": No such file or directory\n";
                StringBuilder sb = new StringBuilder();
                for (String ln : files.get(path).split("\n")) if (ln.contains(kw)) sb.append(ln).append('\n');
                return sb.toString();
            }
            case "base64": {
                if (a.isEmpty()) return I18n.t("base64: 缺少文件名\n");
                String path = resolve(a.get(0));
                if (!files.containsKey(path)) return "base64: " + a.get(0) + ": No such file or directory\n";
                return android.util.Base64.encodeToString(files.get(path).getBytes(), android.util.Base64.NO_WRAP) + "\n";
            }
            case "sha256sum": {
                if (a.isEmpty()) return I18n.t("sha256sum: 缺少文件名\n");
                String path = resolve(a.get(0));
                if (!files.containsKey(path)) return "sha256sum: " + a.get(0) + ": No such file or directory\n";
                try {
                    java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                    byte[] h = md.digest(files.get(path).getBytes("UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    for (byte x : h) sb.append(String.format(Locale.US, "%02x", x));
                    return sb + "  " + a.get(0) + "\n";
                } catch (Exception e) { return I18n.t("sha256sum: 计算失败\n"); }
            }
            case "uname": {
                if (a.isEmpty()) return "Linux\n";
                if (a.contains("-a")) return "Linux " + host + " 5.10.0-demo #1 SMP PREEMPT aarch64 GNU/Linux\n";
                StringBuilder sb = new StringBuilder();
                for (String flag : a) {
                    if (!flag.startsWith("-")) continue;
                    for (int i = 1; i < flag.length(); i++) {
                        char ch = flag.charAt(i);
                        if (ch == 's') sb.append("Linux ");
                        else if (ch == 'n') sb.append(host).append(' ');
                        else if (ch == 'r') sb.append("5.10.0-demo ");
                        else if (ch == 'v') sb.append("#1 SMP PREEMPT ");
                        else if (ch == 'm') sb.append("aarch64 ");
                    }
                }
                String out = sb.length() == 0 ? "Linux\n" : sb.toString().trim() + "\n";
                return out;
            }
            default:
                return null;
        }
    }

    /** 5.5.47 扩展指令：只做本地模拟回显，不联网、不读真实设备、不执行系统命令。 */
    private String runExtra(String c, List<String> a) {
        switch (c) {
            case "arch": return "aarch64\n";
            case "nproc": return "8\n";
            case "lscpu":
                return "Architecture:        aarch64\n"
                        + "CPU op-mode(s):      64-bit\n"
                        + "Byte Order:          Little Endian\n"
                        + "CPU(s):              8\n"
                        + "Model name:          Demo Cortex-A78C (simulated)\n"
                        + "Thread(s) per core:  1\n"
                        + "Core(s) per socket:  8\n"
                        + "CPU MHz:             1800.000\n"
                        + "L3 cache:            4096K\n";
            case "lsblk":
                return "NAME   MAJ:MIN RM   SIZE RO TYPE MOUNTPOINT\n"
                        + "mmcblk0 179:0    0  29.1G  0 disk\n"
                        + "├─mmcblk0p1 179:1 0   8.0G  0 part /system\n"
                        + "├─mmcblk0p2 179:2 0  12.0G  0 part /data\n"
                        + "└─mmcblk0p3 179:3 0   9.0G  0 part /storage\n"
                        + "zram0   252:0    0   2.0G  0 disk [SWAP]\n"
                        + I18n.t("（模拟块设备，不是手机真实分区）\n");
            case "lsusb":
                return "Bus 001 Device 001: ID 1d6b:0002 Demo USB 2.0 Hub\n"
                        + "Bus 001 Device 003: ID dead:beef Demo Keyboard\n"
                        + "Bus 002 Device 004: ID cafe:0001 Demo Storage\n"
                        + I18n.t("（模拟 USB 设备表）\n");
            case "lspci":
                return "00:00.0 Host bridge: Demo SoC Bridge\n"
                        + "00:01.0 Network controller: Demo Wi-Fi 6\n"
                        + "00:02.0 Multimedia controller: Demo Audio\n"
                        + I18n.t("（模拟 PCI 设备表）\n");
            case "stat": {
                if (a.isEmpty()) return I18n.t("stat: 缺少文件\n");
                String raw = a.get(a.size() - 1), path = resolve(raw);
                if (files.containsKey(path)) {
                    String v = files.get(path);
                    return "  File: " + path + "\n  Size: " + v.getBytes().length
                            + " bytes\n  Access: (0644/-rw-r--r--)  Uid: (0/root)  Gid: (0/root)\n"
                            + "  Modify: 2026-01-01 03:14:07 +0000\n  Change: 2026-01-01 03:14:07 +0000\n";
                }
                if (dirs.contains(path)) {
                    return "  File: " + path + "\n  Size: 4096 bytes\n"
                            + "  Access: (0755/-rwxr-xr-x)  Uid: (0/root)  Gid: (0/root)\n"
                            + "  Modify: 2026-01-01 03:10:01 +0000\n";
                }
                return "stat: cannot statx '" + raw + "': No such file or directory\n";
            }
            case "file": {
                if (a.isEmpty()) return I18n.t("file: 缺少文件\n");
                String raw = a.get(a.size() - 1), path = resolve(raw);
                if (dirs.contains(path)) return raw + ": directory\n";
                if (!files.containsKey(path)) return raw + ": cannot open (No such file or directory)\n";
                if (raw.endsWith(".png")) return raw + ": PNG image data, 128 x 128, 8-bit/color RGBA\n";
                if (raw.endsWith(".json")) return raw + ": JSON data\n";
                if (raw.endsWith(".sh")) return raw + ": Bourne-Again shell script, ASCII text executable\n";
                return raw + ": ASCII text\n";
            }
            case "du": {
                String raw = a.isEmpty() ? cwd : a.get(a.size() - 1);
                boolean human = a.contains("-h") || a.contains("-sh");
                String path = resolve(raw);
                long total = 0;
                String prefix = path.equals("/") ? "/" : path + "/";
                for (Map.Entry<String, String> e : files.entrySet()) {
                    if (e.getKey().equals(path) || e.getKey().startsWith(prefix)) total += e.getValue().getBytes().length;
                }
                if (path.equals(cwd) || raw.equals(".")) total = Math.max(total, 4096);
                return (human ? humanSize(total) : String.valueOf(total / 1024)) + "\t" + raw + "\n";
            }
            case "tree": {
                String raw = a.isEmpty() ? cwd : a.get(a.size() - 1);
                String path = resolve(raw);
                if (!dirs.contains(path)) return "tree: " + raw + ": No such file or directory\n";
                StringBuilder sb = new StringBuilder(path.equals("/") ? "/\n" : raw + "\n");
                tree(path, "", sb, 0);
                sb.append(I18n.t("\n2 directories, 6 files（模拟目录树）\n"));
                return sb.toString();
            }
            case "readlink": {
                if (a.isEmpty()) return I18n.t("readlink: 缺少参数\n");
                return resolve(a.get(a.size() - 1)) + "\n";
            }
            case "realpath": {
                if (a.isEmpty()) return I18n.t("realpath: 缺少参数\n");
                return resolve(a.get(a.size() - 1)) + "\n";
            }
            case "basename": {
                if (a.isEmpty()) return I18n.t("basename: 缺少参数\n");
                return base(a.get(0)) + "\n";
            }
            case "dirname": {
                if (a.isEmpty()) return I18n.t("dirname: 缺少参数\n");
                String p = resolve(a.get(0));
                int i = p.lastIndexOf('/');
                return i <= 0 ? "/\n" : p.substring(0, i) + "\n";
            }
            case "md5sum": return digestCmd("MD5", a);
            case "sha1sum": return digestCmd("SHA-1", a);
            case "cksum": {
                if (a.isEmpty()) return I18n.t("cksum: 缺少文件\n");
                String path = resolve(a.get(0));
                if (!files.containsKey(path)) return "cksum: " + a.get(0) + ": No such file or directory\n";
                java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                byte[] b = files.get(path).getBytes();
                crc.update(b);
                return crc.getValue() + " " + b.length + " " + a.get(0) + "\n";
            }
            case "xxd": {
                if (a.isEmpty()) return I18n.t("xxd: 缺少文件\n");
                String path = resolve(a.get(0));
                if (!files.containsKey(path)) return "xxd: " + a.get(0) + ": No such file or directory\n";
                return hexDump(files.get(path).getBytes(), 4, true);
            }
            case "hexdump": {
                if (a.isEmpty()) return I18n.t("hexdump: 缺少文件\n");
                String path = resolve(a.get(0));
                if (!files.containsKey(path)) return "hexdump: " + a.get(0) + ": No such file or directory\n";
                return hexDump(files.get(path).getBytes(), 2, false);
            }
            case "strings": {
                String raw = a.isEmpty() ? cwd : a.get(a.size() - 1);
                String path = resolve(raw);
                if (!files.containsKey(path)) return "strings: " + raw + ": No such file or directory\n";
                String text = files.get(path);
                StringBuilder sb = new StringBuilder();
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("[ -~]{4,}").matcher(text);
                while (m.find()) sb.append(m.group()).append('\n');
                return sb.length() == 0 ? I18n.t("（没有可打印字符串）\n") : sb.toString();
            }
            case "sort": return textFilter(a, "sort");
            case "uniq": return textFilter(a, "uniq");
            case "cut": return textFilter(a, "cut");
            case "tr": return textFilter(a, "tr");
            case "sed": return textFilter(a, "sed");
            case "awk": return textFilter(a, "awk");
            case "diff": {
                if (a.size() < 2) return I18n.t("diff: 缺少两个文件\n");
                String p1 = resolve(a.get(0)), p2 = resolve(a.get(1));
                if (!files.containsKey(p1) || !files.containsKey(p2)) return I18n.t("diff: 文件不存在\n");
                if (files.get(p1).equals(files.get(p2))) return "";
                return "1c1\n< " + firstLine(files.get(p1)) + "\n---\n> " + firstLine(files.get(p2)) + I18n.t("\n（模拟差异，仅比较内存假文件）\n");
            }
            case "tar": {
                if (a.contains("-tf") || a.contains("-tzf") || a.contains("-t")) {
                    return I18n.t("notes.txt\n.bash_history\nopt/lab/targets.json\n（模拟归档清单）\n");
                }
                files.put(resolve("demo-archive.tar.gz"), "SIMULATED TAR ARCHIVE\n");
                return I18n.t("已创建 demo-archive.tar.gz（模拟归档，不写真实存储）\n");
            }
            case "gzip": {
                if (a.isEmpty()) return I18n.t("gzip: 缺少文件\n");
                String path = resolve(a.get(0));
                if (!files.containsKey(path)) return "gzip: " + a.get(0) + ": No such file or directory\n";
                files.put(path + ".gz", files.remove(path));
                return "";
            }
            case "gunzip": {
                if (a.isEmpty()) return I18n.t("gunzip: 缺少文件\n");
                String path = resolve(a.get(0));
                if (!files.containsKey(path) || !path.endsWith(".gz")) return "gunzip: " + a.get(0) + ": not in gzip format\n";
                files.put(path.substring(0, path.length() - 3), files.remove(path));
                return "";
            }
            case "zip": {
                files.put(resolve("demo-bundle.zip"), "SIMULATED ZIP ARCHIVE\n");
                return I18n.t("  adding: notes.txt (deflated 42%)\n  adding: targets.json (deflated 51%)\n（模拟压缩，不写真实存储）\n");
            }
            case "unzip": {
                if (a.contains("-l")) return I18n.t("Archive:  demo-bundle.zip\n  notes.txt\n  targets.json\n2 files（模拟清单）\n");
                return I18n.t("Archive:  demo-bundle.zip\n  inflating: notes.txt\n  inflating: targets.json\n（模拟解压，只写内存假文件）\n");
            }
            case "route":
                return "Kernel IP routing table\nDestination     Gateway         Genmask         Flags Metric Ref    Use Iface\n"
                        + "0.0.0.0         10.0.0.1        0.0.0.0         UG    0      0        0 eth0\n"
                        + "10.0.0.0        0.0.0.0         255.255.255.0   U     0      0        0 eth0\n"
                        + "127.0.0.0       0.0.0.0         255.0.0.0       U     0      0        0 lo\n";
            case "arp":
                return "Address          HWtype  HWaddress           Flags Mask            Iface\n"
                        + "10.0.0.1         ether   00:11:22:33:44:55   C     eth0\n"
                        + "10.0.0.5         ether   aa:bb:cc:dd:ee:ff   C     eth0\n"
                        + I18n.t("（模拟 ARP 邻居表）\n");
            case "traceroute": {
                String target = lastNonOption(a, ip);
                return "traceroute to " + target + I18n.t(" (模拟), 30 hops max\n")
                        + " 1  10.0.0.1      1.204 ms  1.118 ms  1.003 ms\n"
                        + " 2  172.16.31.9   4.882 ms  4.771 ms  4.690 ms\n"
                        + " 3  192.168.44.2  9.331 ms  9.208 ms  9.117 ms\n"
                        + " 4  * * *\n"
                        + " 5  " + target + "  23.442 ms  23.301 ms  23.188 ms\n"
                        + I18n.t("（模拟路径，不发包）\n");
            }
            case "dig": {
                String d = lastNonOption(a, "demo.local");
                return "; <<>> DiG 9.18 (simulated) <<>> " + d + "\n"
                        + ";; ANSWER SECTION:\n" + d + ".\t300\tIN\tA\t" + ip + "\n"
                        + I18n.t(";; Query time: 2 msec（模拟 DNS，不联网）\n");
            }
            case "nslookup": {
                String d = lastNonOption(a, "demo.local");
                return "Server:         10.0.0.1\nAddress:        10.0.0.1\n\n"
                        + "Name:           " + d + "\nAddress:        " + ip + I18n.t("\n（模拟解析）\n");
            }
            case "host": {
                String d = lastNonOption(a, "demo.local");
                return d + " has address " + ip + "\n" + d + I18n.t(" has address 10.0.0.5\n（模拟解析）\n");
            }
            case "whois": {
                String d = lastNonOption(a, "demo.local");
                return "Domain Name: " + d + "\nRegistrar: DEMO REGISTRY (simulated)\n"
                        + "Creation Date: 2024-01-01\nStatus: reserved-demo\n"
                        + I18n.t("（全部为虚构 whois 数据）\n");
            }
            case "nc": {
                String t = lastNonOption(a, "127.0.0.1");
                return I18n.t("Ncat: 正在连接 ") + t + " …\n"
                        + "Ncat: Connected to " + t + I18n.t(":8080（模拟 socket）\n")
                        + "banner: DEMO-SERVICE/1.0\n"
                        + I18n.t("Ncat: 模拟连接已关闭，未发起任何真实网络请求\n");
            }
            case "iptables":
                if (a.contains("-L") || a.contains("--list")) {
                    return "Chain INPUT (policy ACCEPT)\n"
                            + "target     prot opt source               destination\n"
                            + "ACCEPT     tcp  --  0.0.0.0/0            0.0.0.0/0            tcp dpt:22\n"
                            + "DROP       tcp  --  0.0.0.0/0            0.0.0.0/0            tcp dpt:3306\n"
                            + I18n.t("（模拟规则表，不改真实防火墙）\n");
                }
                return I18n.t("（模拟）iptables 规则已加入演示链，真实防火墙未改动\n");
            case "ufw":
                if (a.contains("status")) {
                    return "Status: active\n\n"
                            + "To                         Action      From\n"
                            + "22/tcp                     ALLOW       Anywhere\n"
                            + "80,443/tcp                 ALLOW       Anywhere\n"
                            + "3306/tcp                   DENY        Anywhere\n"
                            + I18n.t("（模拟防火墙状态）\n");
                }
                return I18n.t("（模拟）ufw 操作已记录，真实防火墙未改动\n");
            case "w":
                return " 03:41:07 up 37 min, 1 user, load average: 0.08, 0.12, 0.09\n"
                        + "USER     TTY      FROM             LOGIN@   IDLE   JCPU   PCPU WHAT\n"
                        + "demo     pts/0    10.0.0.5         03:14    0.00s  0.12s  0.03s -bash\n"
                        + I18n.t("（模拟会话表）\n");
            case "who":
                return "demo     pts/0    2026-01-01 03:14 (10.0.0.5)\n";
            case "users": return "root demo\n";
            case "last":
                return "demo     pts/0    10.0.0.5         Thu Jan  1 03:14   still logged in\n"
                        + "reboot   system boot 5.10.0-demo      Thu Jan  1 03:10   still running\n"
                        + "demo     pts/1    10.0.0.5         Wed Dec 31 22:40 - 23:02  (00:22)\n"
                        + I18n.t("（模拟登录历史）\n");
            case "lastlog":
                return "Username         Port     From             Latest\n"
                        + "root                                       **Never logged in**\n"
                        + "demo             pts/0    10.0.0.5         Thu Jan  1 03:14:07 +0000 2026\n"
                        + "sshd                                       **Never logged in**\n";
            case "groups": return "root : root\n";
            case "top":
                return "top - 03:41:07 up 37 min,  1 user,  load average: 0.08, 0.12, 0.09\n"
                        + "Tasks:  68 total,   1 running,  67 sleeping\n"
                        + "%Cpu(s):  3.1 us,  1.2 sy, 95.7 id\n"
                        + "MiB Mem :   1892.0 total,    882.0 free,    403.0 used\n\n"
                        + "  PID USER      PR  NI    VIRT    RES  %CPU  %MEM COMMAND\n"
                        + "    1 root      20   0   22564   9100   0.0   0.1 init\n"
                        + "  412 root      20   0   61208  24120   0.1   0.3 sshd\n"
                        + "  905 demo      20   0   18320  15600   0.0   0.2 bash\n"
                        + " 1201 root      20   0    9800   6200   0.0   0.1 lab-health\n"
                        + I18n.t("（模拟进程表）\n");
            case "kill": case "pkill": {
                String t = a.isEmpty() ? "0" : lastNonOption(a, "0");
                return I18n.t("（模拟）已向 ") + (c.equals("kill") ? "PID " : I18n.t("进程名 ")) + t
                        + I18n.t(" 发送 SIGTERM；不会终止任何真实进程\n");
            }
            case "systemctl":
                if (a.contains("status")) {
                    return "● demo-lab.service - Demo Lab\n"
                            + "     Loaded: loaded (/etc/systemd/system/demo-lab.service)\n"
                            + "     Active: active (running) since Thu 2026-01-01 03:10:01 UTC\n"
                            + I18n.t("（模拟服务状态，不影响手机）\n");
                }
                return I18n.t("（模拟）systemctl ") + String.join(" ", a) + I18n.t(" → 操作完成，真实系统未改动\n");
            case "service":
                return I18n.t("● demo-lab.service - Demo Lab\n   Active: active (running)（模拟）\n");
            case "journalctl": {
                int n = 6;
                for (int i = 0; i < a.size(); i++) if (a.get(i).equals("-n") && i + 1 < a.size()) {
                    try { n = Integer.parseInt(a.get(i + 1)); } catch (Exception ignored) {}
                }
                String[] lines = {
                        "Jan 01 03:10:01 demo systemd[1]: Starting Demo Lab...",
                        "Jan 01 03:10:02 demo lab-init[801]: loaded 3 fictional targets",
                        "Jan 01 03:12:44 demo sshd[812]: Server listening on 0.0.0.0 port 22",
                        "Jan 01 03:14:07 demo sshd[1042]: Accepted password for demo",
                        "Jan 01 03:20:19 demo lab-health[1201]: checks=12 failed=0",
                        "Jan 01 03:41:02 demo lab-health[1201]: checks=12 failed=0"
                };
                StringBuilder sb = new StringBuilder();
                for (int i = Math.max(0, lines.length - n); i < lines.length; i++) sb.append(lines[i]).append('\n');
                return sb.toString();
            }
            case "dmesg":
                return "[    0.000000] Booting Demo Linux 5.10.0-demo (simulated)\n"
                        + "[    0.812441] Memory: 1892MB available\n"
                        + "[    2.104882] virtio_net: eth0 link up, 1000 Mbps\n"
                        + "[    3.912004] demo_lab: initialized fictional target table\n"
                        + "[    6.220119] demo_lab: no real network interfaces touched\n";
            case "crontab":
                if (a.contains("-l")) return I18n.t("*/5 * * * * /opt/lab/healthcheck.sh\n0 3 * * * /opt/lab/rotate-logs.sh\n（模拟 crontab）\n");
                return I18n.t("（模拟）crontab 已更新到内存演示表，真实定时任务未改动\n");
            case "openssl":
                if (a.contains("version")) return "OpenSSL 3.0.11 19 Sep 2023 (simulated)\n";
                if (a.contains("rand")) return I18n.t("a1b2c3d4e5f60718293a4b5c6d7e8f90（模拟随机值）\n");
                if (a.contains("x509")) return I18n.t("Certificate:\n    Subject: CN=demo.local\n    Issuer: CN=Demo CA\n    Not Before: Jan  1 00:00:00 2026 GMT\n    Not After : Jan  1 00:00:00 2027 GMT\n（模拟证书）\n");
                return I18n.t("（模拟）openssl 操作完成，未生成真实密钥\n");
            case "gpg":
                if (a.contains("--list-keys")) return I18n.t("pub   rsa3072 2026-01-01 [SC] DEMO1234FAKE5678\nuid           [ultimate] Demo Operator <demo@example>\nsub   rsa3072 2026-01-01 [E]\n（模拟密钥环）\n");
                return I18n.t("（模拟）gpg 操作完成，未接触真实密钥\n");
            case "hashcat":
                return "hashcat (v6.2.6 simulated)\n"
                        + "Dictionary: /opt/lab/demo-wordlist.txt (fictional)\n"
                        + "Status...........: Cracked\n"
                        + "Recovered........: 2/2 (100.00%)\n"
                        + "Time.Started.....: Thu Jan  1 03:40:02 2026\n"
                        + I18n.t("（模拟破解结果，哈希和字典均为假数据）\n");
            case "john":
                return "Loaded 2 password hashes (simulated)\n"
                        + "demo:demo123          (demo)\n"
                        + "root:root123          (root)\n"
                        + I18n.t("Session completed（纯假数据，不读取真实密码）\n");
            case "hydra":
                return "Hydra v9.5 (simulated)\n"
                        + "[DATA] 3 login tries, 3 valid-looking demo accounts\n"
                        + "[22][ssh] host: demo.local   login: demo   password: demo123\n"
                        + I18n.t("（模拟：不会向任何真实主机发起登录尝试）\n");
            case "sqlmap":
                return "sqlmap 1.8 (simulated)\n"
                        + "Target: http://demo.local/item?id=1 (fictional)\n"
                        + "Parameter: id (GET)\n"
                        + "Type: boolean-based blind\n"
                        + I18n.t("Payload: id=1 AND 1=1（演示占位，不执行注入）\n")
                        + I18n.t("（模拟报告，未发送任何请求）\n");
            case "nikto":
                return "- Nikto v2.5.0 (simulated)\n"
                        + "+ Target: demo.local:80\n"
                        + "+ Server: nginx/1.24.0\n"
                        + I18n.t("+ /admin/: Admin login page found（假结果）\n")
                        + I18n.t("+ 3 items reported（模拟扫描，不发包）\n");
            case "msfconsole":
                return "       =[ metasploit v6.4-demo ]\n"
                        + "+ -- --=[ 0 exploits - 0 auxiliary - 0 post ]\n"
                        + "+ -- --=[ 0 payloads - 0 encoders - 0 nops ]\n"
                        + I18n.t("msf6 > （演示提示符，不加载任何真实模块）\n");
            case "searchsploit":
                return "Exploit Title                         |  Path\n"
                        + "Demo CMS 1.0 - Auth Bypass (fictional) | demo/php/webapps/0001.py\n"
                        + "Demo SSH 2.1 - Weak Banner (fake)     | demo/remote/0002.py\n"
                        + I18n.t("（模拟漏洞库，条目为虚构占位）\n");
            case "getcap": return I18n.t("（模拟）没有发现 capability 条目\n");
            case "findmnt":
                return "TARGET   SOURCE    FSTYPE  OPTIONS\n"
                        + "/        /dev/root ext4    rw,relatime\n"
                        + "/data    /dev/sdb1 f2fs    rw,nosuid\n"
                        + "/tmp     tmpfs     tmpfs   rw,nosuid,size=950M\n";
            case "mount":
                return "/dev/root on / type ext4 (rw,relatime)\n"
                        + "tmpfs on /tmp type tmpfs (rw,nosuid,size=950M)\n"
                        + "/dev/sdb1 on /data type f2fs (rw,nosuid)\n"
                        + I18n.t("（模拟挂载表）\n");
            case "chattr": case "lsattr":
                return I18n.t("（模拟）") + c + I18n.t("：演示文件属性未改动\n");
            case "ssh-keygen":
                return "Generating public/private demo key pair.\n"
                        + I18n.t("Your identification has been saved in /root/.ssh/id_demo（模拟）\n")
                        + I18n.t("Your public key has been saved in /root/.ssh/id_demo.pub（模拟）\n");
            default:
                return null;
        }
    }

    private String digestCmd(String alg, List<String> a) {
        if (a.isEmpty()) return alg.toLowerCase(Locale.US) + I18n.t(": 缺少文件\n");
        String path = resolve(a.get(a.size() - 1));
        if (!files.containsKey(path)) return alg.toLowerCase(Locale.US) + ": " + a.get(a.size() - 1) + ": No such file or directory\n";
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance(alg);
            byte[] h = md.digest(files.get(path).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : h) sb.append(String.format(Locale.US, "%02x", x));
            return sb + "  " + a.get(a.size() - 1) + "\n";
        } catch (Exception e) { return alg.toLowerCase(Locale.US) + I18n.t(": 计算失败\n"); }
    }

    private String textFilter(List<String> a, String mode) {
        if (a.isEmpty()) return mode + I18n.t(": 缺少参数\n");
        String raw = a.get(a.size() - 1), path = resolve(raw);
        if (!files.containsKey(path)) return mode + ": " + raw + ": No such file or directory\n";
        String[] lines = files.get(path).split("\\n", -1);
        StringBuilder sb = new StringBuilder();
        if (mode.equals("sort")) {
            boolean rev = a.contains("-r");
            java.util.List<String> list = new ArrayList<>(Arrays.asList(lines));
            java.util.Collections.sort(list);
            if (rev) java.util.Collections.reverse(list);
            for (String x : list) if (!x.isEmpty()) sb.append(x).append('\n');
            return sb.toString();
        }
        if (mode.equals("uniq")) {
            java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>(Arrays.asList(lines));
            for (String x : set) if (!x.isEmpty()) sb.append(x).append('\n');
            return sb.toString();
        }
        if (mode.equals("cut")) {
            String delim = ":";
            int field = 1;
            for (int i = 0; i < a.size(); i++) {
                if (a.get(i).startsWith("-d") && a.get(i).length() > 2) delim = a.get(i).substring(2, 3);
                if (a.get(i).startsWith("-f")) try { field = Integer.parseInt(a.get(i).substring(2)); } catch (Exception ignored) {}
            }
            for (String x : lines) {
                if (x.isEmpty()) continue;
                String[] f = x.split(java.util.regex.Pattern.quote(delim), -1);
                sb.append(field - 1 < f.length ? f[field - 1] : "").append('\n');
            }
            return sb.toString();
        }
        if (mode.equals("tr")) {
            String from = a.size() > 1 ? a.get(0) : "a", to = a.size() > 2 ? a.get(1) : "A";
            String text = files.get(path).replace(from, to);
            return text.endsWith("\n") ? text : text + "\n";
        }
        if (mode.equals("sed")) {
            String expr = a.size() > 1 ? a.get(0) : "";
            if (expr.startsWith("s/") && expr.endsWith("/")) {
                String[] parts = expr.substring(2, expr.length() - 1).split("/", 2);
                if (parts.length == 2) return files.get(path).replace(parts[0], parts[1]);
            }
            return files.get(path);
        }
        if (mode.equals("awk")) {
            for (String x : lines) {
                if (x.isEmpty()) continue;
                String[] f = x.trim().split("\\s+");
                sb.append(f.length > 0 ? f[0] : "").append('\n');
            }
            return sb.toString();
        }
        return files.get(path);
    }

    private String hexDump(byte[] b, int lines, boolean xxd) {
        int limit = Math.min(b.length, lines * 16);
        StringBuilder sb = new StringBuilder();
        for (int off = 0; off < limit; off += 16) {
            if (xxd) sb.append(String.format(Locale.US, "%08x: ", off));
            else sb.append(String.format(Locale.US, "%07x ", off));
            StringBuilder ascii = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                if (off + i < limit) {
                    int v = b[off + i] & 0xFF;
                    sb.append(String.format(Locale.US, "%02x ", v));
                    ascii.append(v >= 32 && v < 127 ? (char) v : '.');
                } else { sb.append("   "); ascii.append(' '); }
            }
            sb.append(" |").append(ascii).append("|\n");
        }
        return sb.toString();
    }

    private void tree(String path, String prefix, StringBuilder sb, int depth) {
        if (depth > 2) return;
        String p = path.equals("/") ? "/" : path + "/";
        java.util.List<String> ds = new ArrayList<>(), fs = new ArrayList<>();
        for (String d : dirs) if (!d.equals(path) && d.startsWith(p) && d.indexOf('/', p.length()) < 0) ds.add(base(d));
        for (String f : files.keySet()) if (f.startsWith(p)) {
            String rest = f.substring(p.length());
            if (!rest.contains("/")) fs.add(rest);
        }
        java.util.Collections.sort(ds);
        java.util.Collections.sort(fs);
        for (String d : ds) { sb.append(prefix).append("├── ").append(d).append("/\n"); tree(path.equals("/") ? "/" + d : path + "/" + d, prefix + "│   ", sb, depth + 1); }
        for (String f : fs) sb.append(prefix).append("├── ").append(f).append('\n');
    }

    private static String lastNonOption(List<String> a, String def) {
        for (int i = a.size() - 1; i >= 0; i--) if (!a.get(i).startsWith("-")) return a.get(i);
        return def;
    }

    private static String firstLine(String s) {
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    private static String humanSize(long n) {
        if (n < 1024) return n + "B";
        if (n < 1024 * 1024) return String.format(Locale.US, "%.1fK", n / 1024.0);
        return String.format(Locale.US, "%.1fM", n / 1024.0 / 1024.0);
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
