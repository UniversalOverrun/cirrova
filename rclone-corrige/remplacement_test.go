package vfs

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"math/rand"
	"os"
	"sync"
	"testing"
	"time"

	_ "github.com/rclone/rclone/backend/memory"
	"github.com/rclone/rclone/fs"
	"github.com/rclone/rclone/fs/config"
	"github.com/rclone/rclone/vfs/vfscommon"
)

func zfill(c byte, n int) []byte { return bytes.Repeat([]byte{c}, n) }
func zdesc(b []byte, err error) string {
	if err != nil {
		return "ERR " + err.Error()
	}
	if len(b) == 0 {
		return "0 octet"
	}
	return fmt.Sprintf("%c x%d pur=%v", b[0], len(b), bytes.Count(b, b[:1]) == len(b))
}
func zremote(f fs.Fs, n string) ([]byte, error) {
	o, err := f.NewObject(context.Background(), n)
	if err != nil {
		return nil, err
	}
	r, err := o.Open(context.Background())
	if err != nil {
		return nil, err
	}
	defer r.Close()
	return io.ReadAll(r)
}

var zn int

func znew(t *testing.T, hc time.Duration) (fs.Fs, *VFS) {
	_ = config.SetCacheDir(t.TempDir())
	zn++
	f, err := fs.NewFs(context.Background(), fmt.Sprintf(":memory:b%d-%d", zn, time.Now().UnixNano()))
	if err != nil {
		t.Fatal(err)
	}
	_ = f.Mkdir(context.Background(), "")
	opt := vfscommon.Opt
	opt.CacheMode = vfscommon.CacheModeFull
	opt.WriteBack = fs.Duration(400 * time.Millisecond)
	opt.HandleCaching = fs.Duration(hc)
	opt.FastFingerprint = true
	return f, New(context.Background(), f, &opt)
}

func TestZReplace(t *testing.T) {
	for _, hc := range []time.Duration{5 * time.Second, 0} {
		for _, up := range []bool{false, true} {
			for _, mode := range []string{"lu", "nonlu", "ouvert", "ouvertnonlu", "ecrit"} {
				f, v := znew(t, hc)
				A, B := zfill('A', 4192), zfill('B', 5000)
				_ = v.WriteFile("d.md", A, 0666)
				if mode != "ecrit" {
					time.Sleep(time.Second)
				}
				var h Handle
				switch mode {
				case "lu":
					_, _ = v.ReadFile("d.md")
				case "ouvert":
					h, _ = v.OpenFile("d.md", os.O_RDONLY, 0)
					_, _ = h.Read(make([]byte, 10))
				case "ouvertnonlu":
					h, _ = v.OpenFile("d.md", os.O_RDONLY, 0)
				}
				_ = v.WriteFile("d.md.tmp", B, 0666)
				if up {
					time.Sleep(900 * time.Millisecond)
				}
				e := v.Rename("d.md.tmp", "d.md")
				now, ne := v.ReadFile("d.md")
				old := "-"
				if h != nil {
					b := make([]byte, 6000)
					n, re := h.ReadAt(b, 0)
					if re == io.EOF {
						re = nil
					}
					old = zdesc(b[:n], re)
					_ = h.Close()
				}
				time.Sleep(1500 * time.Millisecond)
				later, le := v.ReadFile("d.md")
				rem, rerr := zremote(f, "d.md")
				_, terr := f.NewObject(context.Background(), "d.md.tmp")
				ok := e == nil && bytes.Equal(now, B) && bytes.Equal(later, B) && bytes.Equal(rem, B) && terr != nil
				fmt.Printf("ok=%-5v hc=%v tmpEnvoye=%v %-12s rename=%v relu=%s ancien=%s tard=%s CLOUD=%s\n", ok, hc, up, mode, e, zdesc(now, ne), old, zdesc(later, le), zdesc(rem, rerr))
				if !ok {
					t.Errorf("echec")
				}
				v.Shutdown()
			}
		}
	}
}

// remplacements repetes, lecteurs concurrents, delais aleatoires autour de l'envoi differe
func TestZStress(t *testing.T) {
	hc := 300 * time.Millisecond
	if os.Getenv("ZHC") == "0" {
		hc = 0
	}
	f, v := znew(t, hc)
	defer v.Shutdown()
	const files = 12
	var wg sync.WaitGroup
	stop := make(chan struct{})
	go func() {
		for {
			select {
			case <-stop:
				return
			case <-time.After(150 * time.Millisecond):
				root, _ := v.Root()
				_ = root.readDirTree()
			}
		}
	}()
	var mu sync.Mutex
	bad := map[string]int{}
	fail := func(s string) { mu.Lock(); bad[s]++; mu.Unlock() }
	final := make([][]byte, files)
	for i := range files {
		wg.Add(2)
		name := fmt.Sprintf("f%d", i)
		done := make(chan struct{})
		_ = v.WriteFile(name, zfill('a', 1000), 0666)
		go func() {
			defer wg.Done()
			r := rand.New(rand.NewSource(int64(i)))
			for {
				select {
				case <-done:
					return
				default:
				}
				b, err := v.ReadFile(name)
				if err != nil {
					fail("lecture: " + err.Error())
				} else if len(b) == 0 {
					fail("lecture 0 octet")
				} else if bytes.Count(b, b[:1]) != len(b) {
					fail("lecture melangee")
				}
				time.Sleep(time.Duration(r.Intn(60)) * time.Millisecond)
			}
		}()
		go func() {
			defer wg.Done()
			defer close(done)
			r := rand.New(rand.NewSource(int64(100 + i)))
			for k := range 40 {
				b := zfill(byte('b'+k%20), 1000+r.Intn(4000))
				if err := v.WriteFile(name+".tmp", b, 0666); err != nil {
					fail("ecriture: " + err.Error())
					continue
				}
				time.Sleep(time.Duration(r.Intn(500)) * time.Millisecond)
				if err := v.Rename(name+".tmp", name); err != nil {
					fail("rename: " + err.Error())
					continue
				}
				final[i] = b
				if got, err := v.ReadFile(name); err != nil || !bytes.Equal(got, b) {
					fail("relecture differente")
				}
				time.Sleep(time.Duration(r.Intn(500)) * time.Millisecond)
			}
		}()
	}
	wg.Wait()
	close(stop)
	time.Sleep(2 * time.Second)
	for i := range files {
		rem, err := zremote(f, fmt.Sprintf("f%d", i))
		if _, e := zremote(f, fmt.Sprintf("f%d.tmp", i)); e == nil {
			fail("tmp orphelin")
		}
		if !bytes.Equal(rem, final[i]) {
			fail(fmt.Sprintf("CLOUD faux %s attendu %s", zdesc(rem, err), zdesc(final[i], nil)))
		}
	}
	fmt.Println("STRESS anomalies:", bad)
	if len(bad) > 0 {
		t.Error(bad)
	}
}

// une liste commencee avant une suppression / un remplacement ne doit rien ressusciter
func TestZListePerimee(t *testing.T) {
	f, v := znew(t, 0)
	defer v.Shutdown()
	for _, n := range []string{"suppr", "mod", "ren"} {
		_ = v.WriteFile(n, zfill('A', 3000), 0666)
	}
	time.Sleep(time.Second)
	root, _ := v.Root()
	_ = root.readDirTree()
	when := time.Now()
	entries, _ := f.List(context.Background(), "")
	time.Sleep(20 * time.Millisecond)
	_ = v.Remove("suppr")
	_ = v.WriteFile("mod", zfill('B', 2000), 0666)
	_ = v.WriteFile("neuf", zfill('N', 100), 0666)
	_ = v.Rename("ren", "ren2")
	time.Sleep(time.Second) // envois termines, la vieille liste arrive seulement maintenant
	root.mu.Lock()
	_ = root._readDirFromEntries(entries, nil, when)
	root.mu.Unlock()
	check := func(quand string) {
		if _, err := v.Stat("suppr"); err == nil {
			t.Error(quand, "suppr est revenu")
		}
		if _, err := v.Stat("ren"); err == nil {
			t.Error(quand, "ren est revenu")
		}
		for n, w := range map[string][]byte{"mod": zfill('B', 2000), "neuf": zfill('N', 100), "ren2": zfill('A', 3000)} {
			if b, err := v.ReadFile(n); err != nil || !bytes.Equal(b, w) {
				t.Error(quand, n, zdesc(b, err))
			}
		}
	}
	check("vieille liste:")
	_ = root.readDirTree()
	check("liste fraiche:")
	// un changement fait par un autre PC doit toujours apparaitre
	time.Sleep(20 * time.Millisecond)
	o, _ := f.NewObject(context.Background(), "neuf")
	_ = o.Remove(context.Background())
	_ = root.readDirTree()
	if _, err := v.Stat("neuf"); err == nil {
		t.Error("suppression par un autre PC invisible")
	}
	fmt.Println("LISTE fini, echec =", t.Failed())
}
