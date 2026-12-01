# Downloads a public face benchmark (LFW) at CI time and picks 3 people x 6 photos for the emulator grouping test.
# Nothing from this set is committed to the repository or shipped in the APK.
import os,shutil
from sklearn.datasets import fetch_lfw_people
fetch_lfw_people(min_faces_per_person=100,download_if_missing=True,data_home='lfw')
root='lfw/lfw_home/lfw_funneled'
people=[p for p in ('George_W_Bush','Colin_Powell','Tony_Blair') if os.path.isdir(os.path.join(root,p))]
assert len(people)==3,people
os.makedirs('ci/faces',exist_ok=True)
for p in people:
 for i,f in enumerate(sorted(os.listdir(os.path.join(root,p)))[:6]):shutil.copy(os.path.join(root,p,f),f'ci/faces/{p}_{i}.jpg')
print(sorted(os.listdir('ci/faces')))
