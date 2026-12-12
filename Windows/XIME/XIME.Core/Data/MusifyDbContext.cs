using System;
using System.IO;
using Microsoft.EntityFrameworkCore;
using XIME.Core.Models;

namespace XIME.Core.Data;

public class MusifyDbContext : DbContext
{
    public DbSet<Track> Tracks { get; set; } = null!;
    public DbSet<DbPlaylist> Playlists { get; set; } = null!;
    public DbSet<DbPlaylistTrack> PlaylistTracks { get; set; } = null!;

    public string DbPath { get; }

    public MusifyDbContext()
    {
        var folder = Environment.SpecialFolder.LocalApplicationData;
        var path = Environment.GetFolderPath(folder);
        DbPath = Path.Join(path, "Musify", "musify.db");
        Directory.CreateDirectory(Path.GetDirectoryName(DbPath)!);
    }

    protected override void OnConfiguring(DbContextOptionsBuilder options)
        => options.UseSqlite($"Data Source={DbPath}");

    protected override void OnModelCreating(ModelBuilder modelBuilder)
    {
        modelBuilder.Entity<Track>()
            .HasKey(t => t.Id);

        modelBuilder.Entity<DbPlaylistTrack>()
            .HasOne(pt => pt.Playlist)
            .WithMany(p => p.Tracks)
            .HasForeignKey(pt => pt.PlaylistId);

        modelBuilder.Entity<DbPlaylistTrack>()
            .HasOne(pt => pt.Track)
            .WithMany()
            .HasForeignKey(pt => pt.TrackId);
    }
}
