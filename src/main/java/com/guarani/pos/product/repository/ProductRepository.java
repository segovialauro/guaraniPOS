package com.guarani.pos.product.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.guarani.pos.product.model.Product;

public interface ProductRepository extends JpaRepository<Product, Long> {

    @Query("""
        select new com.guarani.pos.product.dto.CatalogProduct(p.id, p.codigo, p.nombre, p.categoria,
            p.precioVenta, p.precioVentaMayorista, p.cantidadMayoristaMinima, p.stockActual,
            p.unidadMedida, p.codigoBarras, p.activo)
        from Product p where p.company.id = :companyId and p.activo = true
        and (:q = '' or locate(lower(:q), lower(p.nombre)) > 0 or locate(lower(:q), lower(p.codigo)) > 0
             or p.codigoBarras = :q)
        order by p.nombre
        """)
    List<com.guarani.pos.product.dto.CatalogProduct> catalog(Long companyId, String q);

    interface CatalogKey {
        String getCodigo();
        String getCodigoBarras();
    }

    List<CatalogKey> findAllByCompanyId(Long companyId);

	List<Product> findByCompanyIdOrderByNombreAsc(Long companyId);

	List<Product> findByCompanyIdAndNombreContainingIgnoreCaseOrderByNombreAsc(Long companyId, String nombre);

	Optional<Product> findByIdAndCompanyId(Long id, Long companyId);

	boolean existsByCompanyIdAndCodigoIgnoreCase(Long companyId, String codigo);

	boolean existsByCompanyIdAndCodigoIgnoreCaseAndIdNot(Long companyId, String codigo, Long id);

	boolean existsByCompanyIdAndCodigoBarrasIgnoreCase(Long companyId, String codigoBarras);

	boolean existsByCompanyIdAndCodigoBarrasIgnoreCaseAndIdNot(Long companyId, String codigoBarras, Long id);

	@Query("""
			    select p
			    from Product p
			    where p.company.id = :companyId
			      and (
			        lower(p.nombre) like lower(concat('%', :q, '%'))
			        or lower(p.codigo) like lower(concat('%', :q, '%'))
			      )
			    order by p.nombre asc
			""")
	List<Product> search(Long companyId, String q);
	
	Optional<Product> findByCompanyIdAndCodigoBarras(Long companyId, String codigoBarras);

}
