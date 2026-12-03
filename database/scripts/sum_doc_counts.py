import re

p = '/home/wangchong/projects/diewei/docs/03-database/DATA_DICTIONARY.md'
cols = cons = idxs = 0
rows = 0
for line in open(p, encoding='utf-8'):
    m = re.match(r'^\|\s*(\d+)\s*\|\s*`[^`]+`\s*\|[^|]*\|[^|]*\|[^|]*\|\s*(\d+)\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|', line)
    if m:
        rows += 1
        cols += int(m.group(2))
        cons += int(m.group(3))
        idxs += int(m.group(4))

print('表格行数(应为63):', rows)
print('列数合计:', cols)
print('约束合计:', cons)
print('索引合计:', idxs)
