using System.Collections.Concurrent;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

namespace FreakyVilleLootTracker;

public sealed class MainForm : Form
{
    private readonly Label status = new() { AutoSize = true, Text = "Waiting for Minecraft integration..." };
    private readonly TextBox filter = new() { Width = 480, PlaceholderText = "Optional item IDs, comma-separated (e.g. minecraft:diamond,minecraft:diamond_chestplate)" };
    private readonly ListView feed = new() { View = View.Details, FullRowSelect = true, GridLines = true, Dock = DockStyle.Fill };
    private readonly Button clear = new() { Text = "Clear history", AutoSize = true };
    private readonly Button apply = new() { Text = "Apply filter", AutoSize = true };
    private readonly Label help = new() { AutoSize = true, Text = "Blank filter = all items. History clears automatically when Minecraft disconnects." };
    private readonly HashSet<string> allowed = new(StringComparer.OrdinalIgnoreCase);
    private readonly List<PickupRow> rows = new();
    private TcpListener? listener;
    private CancellationTokenSource stop = new();
    private volatile bool bridgeConnected;
    private volatile bool portBusy;

    public MainForm()
    {
        Text = "FreakyVille Loot Tracker — Minecraft 1.8.9";
        Width = 1050;
        Height = 650;
        StartPosition = FormStartPosition.CenterScreen;

        feed.Columns.Add("Time", 100);
        feed.Columns.Add("Player", 170);
        feed.Columns.Add("Item", 280);
        feed.Columns.Add("Qty", 65);
        feed.Columns.Add("Enchantments", 340);

        var top = new FlowLayoutPanel { Dock = DockStyle.Top, Height = 76, Padding = new Padding(8), AutoSize = false };
        top.Controls.Add(status);
        top.Controls.Add(new Label { Text = "Item filter:", AutoSize = true, Margin = new Padding(18, 7, 4, 0) });
        top.Controls.Add(filter);
        top.Controls.Add(apply);
        top.Controls.Add(clear);
        var bottom = new Panel { Dock = DockStyle.Bottom, Height = 30, Padding = new Padding(8, 4, 8, 4) };
        bottom.Controls.Add(help);
        Controls.Add(feed);
        Controls.Add(bottom);
        Controls.Add(top);

        apply.Click += (_, _) => ApplyFilter();
        clear.Click += (_, _) => { rows.Clear(); feed.Items.Clear(); };
        FormClosed += (_, _) => { stop.Cancel(); listener?.Stop(); };

        _ = Task.Run(ListenLoop);
        var uiTimer = new System.Windows.Forms.Timer { Interval = 500 };
        uiTimer.Tick += (_, _) => status.Text = portBusy ? "Port 28765 is in use. Close the other tracker window and restart." : bridgeConnected ? "Bridge connected — listening on 127.0.0.1:28765" : "Waiting for Minecraft integration on 127.0.0.1:28765...";
        uiTimer.Start();
    }

    private void ApplyFilter()
    {
        allowed.Clear();
        foreach (var part in filter.Text.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
            allowed.Add(part);
        RefreshFeed();
    }

    private bool PassesFilter(PickupRow row) => allowed.Count == 0 || allowed.Contains(row.ItemId);

    private async Task ListenLoop()
    {
        listener = new TcpListener(IPAddress.Loopback, 28765);
        try { listener.Start(); }
        catch (SocketException) { portBusy = true; return; }
        while (!stop.IsCancellationRequested)
        {
            TcpClient client;
            try { client = await listener.AcceptTcpClientAsync(stop.Token); }
            catch { break; }

            _ = Task.Run(async () =>
            {
                bridgeConnected = true;
                try
                {
                    using (client)
                    using (var stream = client.GetStream())
                    using (var reader = new StreamReader(stream, Encoding.UTF8))
                    {
                        while (!stop.IsCancellationRequested)
                        {
                            var line = await reader.ReadLineAsync();
                            if (line == null) break;
                            HandleMessage(line);
                        }
                    }
                }
                catch { }
                finally { bridgeConnected = false; }
            });
        }
    }

    private void HandleMessage(string json)
    {
        try
        {
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;
            var type = root.TryGetProperty("type", out var t) ? t.GetString() : "";
            if (type == "disconnect")
            {
                BeginInvoke(() => { rows.Clear(); feed.Items.Clear(); });
                return;
            }
            if (type != "pickup") return;

            var row = new PickupRow
            {
                Time = DateTime.Now,
                Player = GetString(root, "player"),
                ItemId = GetString(root, "itemId"),
                ItemName = GetString(root, "itemName"),
                Enchantments = GetString(root, "enchantments"),
                VariantKey = GetString(root, "variantKey"),
                Count = root.TryGetProperty("count", out var count) ? count.GetInt32() : 1
            };

            BeginInvoke(() =>
            {
                // Merge only immediately consecutive pickups with the same player and exact variant.
                if (rows.Count > 0)
                {
                    var last = rows[0];
                    if (last.Player == row.Player &&
                        last.VariantKey == row.VariantKey &&
                        (row.Time - last.Time).TotalSeconds <= 5)
                    {
                        last.Count += row.Count;
                        last.Time = row.Time;
                        RefreshFeed();
                        return;
                    }
                }

                rows.Insert(0, row);
                if (rows.Count > 1000) rows.RemoveAt(rows.Count - 1);
                RefreshFeed();
            });
        }
        catch { /* Ignore malformed local messages; never crash the UI. */ }
    }

    private static string GetString(JsonElement root, string name) =>
        root.TryGetProperty(name, out var value) ? value.GetString() ?? "" : "";

    private void RefreshFeed()
    {
        feed.BeginUpdate();
        feed.Items.Clear();
        foreach (var row in rows.Where(PassesFilter))
        {
            var item = new ListViewItem(row.Time.ToString("HH:mm:ss"));
            item.SubItems.Add(row.Player);
            item.SubItems.Add(row.ItemName);
            item.SubItems.Add(row.Count.ToString());
            item.SubItems.Add(string.IsNullOrWhiteSpace(row.Enchantments) ? "—" : row.Enchantments);
            feed.Items.Add(item);
        }
        feed.EndUpdate();
    }

    private sealed class PickupRow
    {
        public DateTime Time { get; set; }
        public string Player { get; set; } = "";
        public string ItemId { get; set; } = "";
        public string ItemName { get; set; } = "";
        public string Enchantments { get; set; } = "";
        public string VariantKey { get; set; } = "";
        public int Count { get; set; }
    }
}
