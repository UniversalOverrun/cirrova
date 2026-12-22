package vfs

import (
	"context"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/config"
	"github.com/rclone/rclone/vfs/vfscommon"
)

const yexcl = os.O_RDWR | os.O_CREATE | os.O_EXCL

// yfichiers liste ce que le cache contient encore pour a.lock ; sous = vfs, vfsMeta ou vfsSetAside
func yfichiers(sous string) (r []string) {
	_ = filepath.Walk(filepath.Join(config.GetCacheDir(), sous), func(p string, fi os.FileInfo, err error) error {
		if err == nil && !fi.IsDir() && strings.HasSuffix(p, "a.lock") {
			r = append(r, p)
		}
		return nil
	})
	return r
}

func yverif(t *testing.T, quoi string, ok bool) {
	t.Helper()
	if !ok {
		t.Errorf("ÉCHEC : %s", quoi)
	}
}

// yredemarre ouvre un nouveau VFS sur le même cloud et le même cache
func yredemarre(f fs.Fs) *VFS {
	opt := vfscommon.Opt
	opt.CacheMode = vfscommon.CacheModeFull
	opt.WriteBack = fs.Duration(200 * time.Millisecond)
	opt.HandleCaching = 0
	opt.FastFingerprint = true
	opt.ReadWait = fs.Duration(21 * time.Millisecond) // réglage différent : sinon rclone rend le VFS précédent
	return New(context.Background(), f, &opt)
}

func ycreation(t *testing.T, v *VFS) {
	t.Helper()
	h, err := v.OpenFile("a.lock", yexcl, 0666)
	if err != nil {
		t.Errorf("ÉCHEC : création refusée : %v", err)
		return
	}
	_, _ = h.Write([]byte("nouveau"))
	_ = h.Close()
	b, err := v.ReadFile("a.lock")
	yverif(t, "contenu du nouveau fichier : "+string(b), err == nil && string(b) == "nouveau")
	yverif(t, "suppression du nouveau fichier", v.Remove("a.lock") == nil)
}

// Fichier supprimé avant la fermeture de sa dernière poignée : ce que fait toujours WinFsp.
func TestZFantomeSuppressionOuvert(t *testing.T) {
	for _, envoye := range []bool{false, true} {
		_, v := znew(t, 0)
		h, err := v.OpenFile("a.lock", yexcl, 0666)
		if err != nil {
			t.Fatal(err)
		}
		_, _ = h.Write([]byte("verrou"))
		if envoye {
			_ = h.Close()
			time.Sleep(900 * time.Millisecond)
			h, _ = v.OpenFile("a.lock", os.O_RDWR, 0)
			_, _ = h.Read(make([]byte, 1))
		}
		donnees := yfichiers("vfs")
		yverif(t, "suppression", v.Remove("a.lock") == nil)
		_ = h.Close()
		yverif(t, "il reste une fiche dans vfsMeta", len(yfichiers("vfsMeta")) == 0)
		// Windows peut refuser d'effacer le fichier du cache (antivirus) : il reste alors là
		if err := os.WriteFile(donnees[0], []byte("verrou"), 0600); err != nil {
			t.Fatal(err)
		}
		ycreation(t, v)
		v.Shutdown()
	}
}

// Fantôme laissé par une ancienne version : mis de côté au démarrage, jamais effacé.
func TestZFantomeDemarrage(t *testing.T) {
	for _, c := range []struct {
		dirty         string
		contenu       string
		cote, envoyes int
	}{{"false", "travail", 1, 0}, {"false", "", 0, 0}, {"true", "travail", 0, 1}} {
		f, v := znew(t, 0)
		_ = v.WriteFile("a.lock", []byte("x"), 0666)
		d, m := yfichiers("vfs")[0], yfichiers("vfsMeta")[0]
		_ = v.Remove("a.lock")
		v.Shutdown()
		_ = os.MkdirAll(filepath.Dir(d), 0700)
		_ = os.MkdirAll(filepath.Dir(m), 0700)
		_ = os.WriteFile(d, []byte(c.contenu), 0600)
		_ = os.WriteFile(m, []byte(`{"ModTime":"2026-01-02T03:04:05Z","ATime":"`+time.Now().Format(time.RFC3339)+`","Size":7,"Rs":null,"Fingerprint":"","Dirty":`+c.dirty+`}`), 0600)

		v = yredemarre(f)
		time.Sleep(700 * time.Millisecond)
		cote := yfichiers("vfsSetAside")
		yverif(t, "mis de côté", len(cote) == c.cote)
		for _, p := range cote {
			b, _ := os.ReadFile(p)
			yverif(t, "contenu mis de côté", string(b) == c.contenu)
		}
		b, err := zremote(f, "a.lock")
		if c.envoyes == 1 {
			yverif(t, "fichier en attente envoyé", err == nil && string(b) == c.contenu)
			_ = v.Remove("a.lock")
		} else {
			yverif(t, "rien n'est renvoyé au cloud", err != nil)
		}
		ycreation(t, v)
		v.Shutdown()
	}
}
